use crate::models::{
    AppSettings, AudioPlaybackState, CustomVoice, VoiceCatalogEntryRaw, VoiceCatalogItem,
};
use rodio::source::SineWave;
use rodio::{Decoder, OutputStream, Sink, Source};
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{BufReader, Read};
use std::path::{Path, PathBuf};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter};
use tokio::io::AsyncWriteExt;

pub const AUDIO_STATE_EVENT: &str = "nida://audio-state";
pub const DOWNLOAD_PROGRESS_EVENT: &str = "nida://voice-download-progress";

const TICK: Duration = Duration::from_millis(50);
const TAKBEER_LENGTH: Duration = Duration::from_secs(12);
const TAKBEER_FADE_OUT: Duration = Duration::from_secs(2);
const CHIME_NOTES: [f32; 3] = [523.25, 659.25, 783.99];
const CHIME_NOTE: Duration = Duration::from_millis(900);
const MAX_VOICE_BYTES: u64 = 50 * 1024 * 1024;
const VOICE_KINDS: [&str; 3] = ["regular", "fajr", "dua"];
const VOICE_EXTENSIONS: [&str; 4] = ["mp3", "wav", "ogg", "flac"];

pub enum AudioSource {
    File(PathBuf),
    Takbeer(PathBuf),
    Chime,
}

pub struct PlayRequest {
    pub source: AudioSource,
    pub volume: u8,
    pub fade_in_seconds: u8,
    pub follow_up: Option<PathBuf>,
    pub meta: AudioPlaybackState,
}

enum Command {
    Play(PlayRequest),
    Stop,
    Measured { token: u64, seconds: u32 },
}

#[derive(Clone)]
pub struct AudioHandle {
    sender: Sender<Command>,
    state: Arc<Mutex<AudioPlaybackState>>,
}

impl AudioHandle {
    pub fn play(&self, mut request: PlayRequest) {
        request.meta.is_playing = true;
        request.meta.elapsed_seconds = 0;
        *crate::lock(&self.state) = request.meta.clone();
        let _ = self.sender.send(Command::Play(request));
    }

    pub fn play_file(
        &self,
        path: PathBuf,
        volume: u8,
        fade_in_secs: u8,
        follow_up_dua_path: Option<PathBuf>,
        meta: AudioPlaybackState,
    ) {
        self.play(PlayRequest {
            source: AudioSource::File(path),
            volume,
            fade_in_seconds: fade_in_secs,
            follow_up: follow_up_dua_path,
            meta,
        });
    }

    pub fn play_chime(&self, volume: u8, meta: AudioPlaybackState) {
        self.play(PlayRequest {
            source: AudioSource::Chime,
            volume,
            fade_in_seconds: 0,
            follow_up: None,
            meta,
        });
    }

    pub fn stop(&self) {
        *crate::lock(&self.state) = AudioPlaybackState::default();
        let _ = self.sender.send(Command::Stop);
    }

    pub fn state(&self) -> AudioPlaybackState {
        crate::lock(&self.state).clone()
    }

    pub fn is_playing(&self) -> bool {
        crate::lock(&self.state).is_playing
    }
}

pub fn spawn<F>(publish: F) -> AudioHandle
where
    F: Fn(&AudioPlaybackState) + Send + 'static,
{
    let (sender, receiver) = mpsc::channel();
    let state = Arc::new(Mutex::new(AudioPlaybackState::default()));
    let shared = state.clone();
    let measurements = sender.clone();
    let _ = std::thread::Builder::new()
        .name("nida-audio".to_string())
        .spawn(move || worker(receiver, measurements, shared, publish));
    AudioHandle { sender, state }
}

struct Playing {
    _stream: OutputStream,
    sink: Sink,
    target: f32,
    fade_in: Duration,
    fade_out_at: Option<Duration>,
    started: Instant,
    follow_up: Option<PathBuf>,
    unmeasured: Option<PathBuf>,
    token: u64,
    meta: AudioPlaybackState,
}

fn decode(path: &Path) -> Option<Decoder<BufReader<File>>> {
    Decoder::new(BufReader::new(File::open(path).ok()?)).ok()
}

fn seconds_of<S: Source>(source: &S) -> u32
where
    S::Item: rodio::Sample,
{
    source
        .total_duration()
        .map(|duration| duration.as_secs() as u32)
        .unwrap_or(0)
}

pub fn measure_seconds(path: &Path) -> u32 {
    decode(path)
        .map(|decoder| {
            let per_second = decoder.sample_rate() as u64 * decoder.channels() as u64;
            (decoder.count() as u64 / per_second.max(1)) as u32
        })
        .unwrap_or(0)
}

fn measure_in_background(sender: &Sender<Command>, token: u64, path: PathBuf) {
    let sender = sender.clone();
    let _ = std::thread::Builder::new()
        .name("nida-audio-measure".to_string())
        .spawn(move || {
            let seconds = measure_seconds(&path);
            let _ = sender.send(Command::Measured { token, seconds });
        });
}

fn append_chime(sink: &Sink) -> u32 {
    for frequency in CHIME_NOTES {
        let tone = SineWave::new(frequency)
            .mix(SineWave::new(frequency * 2.0).amplify(0.3))
            .mix(SineWave::new(frequency * 3.0).amplify(0.1))
            .take_duration(CHIME_NOTE)
            .fade_out(CHIME_NOTE)
            .fade_in(Duration::from_millis(25))
            .amplify(0.35);
        sink.append(tone);
    }
    let total = CHIME_NOTE * CHIME_NOTES.len() as u32;
    total.as_secs_f32().ceil() as u32
}

struct Appended {
    seconds: u32,
    fade_in: Duration,
    fade_out_at: Option<Duration>,
    unmeasured: Option<PathBuf>,
}

fn append_source(sink: &Sink, source: &AudioSource, fade_in_seconds: u8) -> Appended {
    match source {
        AudioSource::File(path) => {
            if let Some(decoder) = decode(path) {
                let seconds = seconds_of(&decoder);
                sink.append(decoder);
                return Appended {
                    seconds,
                    fade_in: Duration::from_secs(fade_in_seconds as u64),
                    fade_out_at: None,
                    unmeasured: (seconds == 0).then(|| path.clone()),
                };
            }
        }
        AudioSource::Takbeer(path) => {
            if let Some(decoder) = decode(path) {
                let seconds = match seconds_of(&decoder) {
                    0 => TAKBEER_LENGTH.as_secs() as u32,
                    full => full.min(TAKBEER_LENGTH.as_secs() as u32),
                };
                sink.append(decoder.take_duration(TAKBEER_LENGTH));
                return Appended {
                    seconds,
                    fade_in: Duration::from_secs(fade_in_seconds.min(2) as u64),
                    fade_out_at: Some(TAKBEER_LENGTH),
                    unmeasured: None,
                };
            }
        }
        AudioSource::Chime => {}
    }
    Appended {
        seconds: append_chime(sink),
        fade_in: Duration::ZERO,
        fade_out_at: None,
        unmeasured: None,
    }
}

fn open(request: PlayRequest) -> Option<Playing> {
    let (stream, handle) = OutputStream::try_default().ok()?;
    let sink = Sink::try_new(&handle).ok()?;
    let Appended {
        seconds,
        fade_in,
        fade_out_at,
        unmeasured,
    } = append_source(&sink, &request.source, request.fade_in_seconds);
    let target = request.volume.min(100) as f32 / 100.0;
    sink.set_volume(if fade_in.is_zero() { target } else { 0.0 });
    let mut meta = request.meta;
    meta.is_playing = true;
    meta.elapsed_seconds = 0;
    meta.duration_seconds = seconds;
    Some(Playing {
        _stream: stream,
        sink,
        target,
        fade_in,
        fade_out_at,
        started: Instant::now(),
        follow_up: request.follow_up,
        unmeasured,
        token: 0,
        meta,
    })
}

pub fn gain_at(elapsed: Duration, fade_in: Duration, fade_out_at: Option<Duration>) -> f32 {
    let mut gain = 1.0f32;
    if !fade_in.is_zero() {
        gain = (elapsed.as_secs_f32() / fade_in.as_secs_f32()).min(1.0);
    }
    if let Some(end) = fade_out_at {
        let remaining = end.saturating_sub(elapsed).as_secs_f32();
        gain = gain.min(remaining / TAKBEER_FADE_OUT.as_secs_f32());
    }
    gain.clamp(0.0, 1.0)
}

fn advance(playing: &mut Playing) -> (bool, bool) {
    let mut changed = false;
    if playing.sink.empty() {
        let next = playing
            .follow_up
            .take()
            .and_then(|path| decode(&path).map(|decoder| (decoder, path)));
        let Some((decoder, path)) = next else {
            return (true, true);
        };
        playing.meta.duration_seconds = seconds_of(&decoder);
        playing.unmeasured = (playing.meta.duration_seconds == 0).then_some(path);
        playing.meta.elapsed_seconds = 0;
        playing.fade_in = Duration::ZERO;
        playing.fade_out_at = None;
        playing.started = Instant::now();
        playing.sink.set_volume(playing.target);
        playing.sink.append(decoder);
        changed = true;
    }
    let elapsed = playing.started.elapsed();
    playing
        .sink
        .set_volume(playing.target * gain_at(elapsed, playing.fade_in, playing.fade_out_at));
    let mut seconds = elapsed.as_secs() as u32;
    if playing.meta.duration_seconds > 0 {
        seconds = seconds.min(playing.meta.duration_seconds);
    }
    if seconds != playing.meta.elapsed_seconds {
        playing.meta.elapsed_seconds = seconds;
        changed = true;
    }
    (false, changed)
}

fn worker<F>(
    receiver: Receiver<Command>,
    measurements: Sender<Command>,
    shared: Arc<Mutex<AudioPlaybackState>>,
    publish: F,
) where
    F: Fn(&AudioPlaybackState),
{
    let share = |state: AudioPlaybackState| {
        *crate::lock(&shared) = state.clone();
        publish(&state);
    };
    let mut playing: Option<Playing> = None;
    let mut tokens = 0u64;
    loop {
        let next = match playing {
            Some(_) => receiver.recv_timeout(TICK),
            None => receiver.recv().map_err(|_| RecvTimeoutError::Disconnected),
        };
        match next {
            Ok(Command::Play(request)) => {
                drop(playing.take());
                playing = open(request);
                share(
                    playing
                        .as_ref()
                        .map(|current| current.meta.clone())
                        .unwrap_or_default(),
                );
            }
            Ok(Command::Stop) => {
                playing = None;
                share(AudioPlaybackState::default());
            }
            Ok(Command::Measured { token, seconds }) => {
                if let Some(current) = playing.as_mut()
                    && current.token == token
                    && seconds > 0
                {
                    current.meta.duration_seconds = seconds;
                    share(current.meta.clone());
                }
            }
            Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => break,
        }
        if let Some(current) = playing.as_mut() {
            let (finished, changed) = advance(current);
            if finished {
                playing = None;
                share(AudioPlaybackState::default());
                continue;
            }
            if let Some(path) = current.unmeasured.take() {
                tokens += 1;
                current.token = tokens;
                measure_in_background(&measurements, tokens, path);
            }
            if changed {
                share(current.meta.clone());
            }
        }
    }
}

pub fn catalog() -> Vec<VoiceCatalogEntryRaw> {
    serde_json::from_str(include_str!("../resources/voices.json")).unwrap_or_default()
}

pub fn voices_dir() -> PathBuf {
    crate::settings::app_dir().join("voices")
}

fn bundled_file(resource_dir: Option<&Path>, filename: &str) -> Option<PathBuf> {
    let mut candidates = Vec::new();
    if let Some(dir) = resource_dir {
        candidates.push(dir.join("resources").join("audio").join(filename));
    }
    #[cfg(debug_assertions)]
    candidates.push(
        Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("resources")
            .join("audio")
            .join(filename),
    );
    candidates.into_iter().find(|path| path.is_file())
}

fn path_text(path: &Path) -> String {
    path.to_string_lossy().into_owned()
}

fn is_local_path(path: &Path) -> bool {
    let raw = path.to_string_lossy();
    if raw.starts_with(r"\\") {
        return false;
    }
    !matches!(
        path.components().next(),
        Some(std::path::Component::Prefix(prefix))
            if matches!(
                prefix.kind(),
                std::path::Prefix::UNC(_, _)
                    | std::path::Prefix::VerbatimUNC(_, _)
                    | std::path::Prefix::DeviceNS(_)
            )
    )
}

fn managed_custom_file(root: &Path, path: &Path) -> Option<PathBuf> {
    if !is_local_path(path) {
        return None;
    }
    let custom_dir = root.join("custom");
    if is_redirected(root) || is_redirected(&custom_dir) {
        return None;
    }
    if path.parent() != Some(custom_dir.as_path()) || is_redirected(path) {
        return None;
    }
    Some(path.to_path_buf())
}

pub fn list_voices(resource_dir: Option<&Path>, settings: &AppSettings) -> Vec<VoiceCatalogItem> {
    list_voices_in(&voices_dir(), resource_dir, settings)
}

fn list_voices_in(
    root: &Path,
    resource_dir: Option<&Path>,
    settings: &AppSettings,
) -> Vec<VoiceCatalogItem> {
    let mut voices: Vec<VoiceCatalogItem> = catalog()
        .into_iter()
        .map(|entry| {
            let local = if entry.bundled {
                bundled_file(resource_dir, &entry.filename)
            } else {
                Some(root.join(&entry.filename)).filter(|path| path.is_file())
            };
            VoiceCatalogItem {
                id: entry.id,
                name: entry.name,
                origin: entry.origin,
                kind: entry.kind,
                bundled: entry.bundled,
                downloaded: local.is_some(),
                custom: false,
                size_kb: entry.size_kb,
                local_path: local.as_deref().map(path_text),
            }
        })
        .collect();
    voices.extend(settings.custom_voices.iter().map(|voice| {
        let managed = managed_custom_file(root, Path::new(&voice.file_path));
        let size = managed
            .as_deref()
            .and_then(|path| fs::metadata(path).ok())
            .filter(|meta| meta.is_file());
        VoiceCatalogItem {
            id: voice.id.clone(),
            name: voice.name.clone(),
            origin: "Custom".to_string(),
            kind: voice.kind.clone(),
            bundled: false,
            downloaded: size.is_some(),
            custom: true,
            size_kb: size
                .as_ref()
                .map(|meta| (meta.len() / 1024) as u32)
                .unwrap_or(0),
            local_path: size.map(|_| voice.file_path.clone()),
        }
    }));
    voices
}

pub fn resolve_voice(
    resource_dir: Option<&Path>,
    settings: &AppSettings,
    voice_id: &str,
) -> Option<(VoiceCatalogItem, PathBuf)> {
    let voice = list_voices(resource_dir, settings)
        .into_iter()
        .find(|voice| voice.id == voice_id)?;
    let path = PathBuf::from(voice.local_path.clone()?);
    Some((voice, path))
}

fn is_redirected(path: &Path) -> bool {
    let Ok(meta) = fs::symlink_metadata(path) else {
        return false;
    };
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x400;
        meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0
    }
    #[cfg(not(windows))]
    {
        meta.file_type().is_symlink()
    }
}

fn require_managed(dirs: &[&Path]) -> Result<(), String> {
    if dirs.iter().any(|dir| is_redirected(dir)) {
        return Err("The voices folder points to another location".to_string());
    }
    Ok(())
}

fn downloads_in_flight() -> &'static Mutex<HashSet<String>> {
    static IN_FLIGHT: OnceLock<Mutex<HashSet<String>>> = OnceLock::new();
    IN_FLIGHT.get_or_init(|| Mutex::new(HashSet::new()))
}

struct DownloadSlot(String);

impl DownloadSlot {
    fn claim(voice_id: &str) -> Option<Self> {
        crate::lock(downloads_in_flight())
            .insert(voice_id.to_string())
            .then(|| Self(voice_id.to_string()))
    }
}

impl Drop for DownloadSlot {
    fn drop(&mut self) {
        crate::lock(downloads_in_flight()).remove(&self.0);
    }
}

fn clear_stale_parts(dir: &Path, filename: &str) {
    let prefix = format!("{filename}.");
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        if name.starts_with(&prefix) && name.ends_with(".part") {
            let _ = fs::remove_file(entry.path());
        }
    }
}

fn emit_progress(app: &AppHandle, voice_id: &str, progress: u8) {
    let _ = app.emit(
        DOWNLOAD_PROGRESS_EVENT,
        serde_json::json!({ "voiceId": voice_id, "progress": progress }),
    );
}

async fn fetch_voice(
    app: &AppHandle,
    voice_id: &str,
    url: &str,
    expected_bytes: u64,
    partial: &Path,
) -> Result<(), String> {
    let mut response = crate::location::download_http()?
        .get(url)
        .send()
        .await
        .and_then(|response| response.error_for_status())
        .map_err(|e| e.to_string())?;
    let total = response.content_length().unwrap_or(expected_bytes).max(1);
    let mut file = tokio::fs::File::create(partial)
        .await
        .map_err(|e| e.to_string())?;
    let mut received = 0u64;
    let mut last = 0u8;
    emit_progress(app, voice_id, 0);
    while let Some(chunk) = response.chunk().await.map_err(|e| e.to_string())? {
        received += chunk.len() as u64;
        if received > MAX_VOICE_BYTES {
            return Err("The download is larger than 50 MB".to_string());
        }
        file.write_all(&chunk).await.map_err(|e| e.to_string())?;
        let progress = (received.saturating_mul(100) / total).min(99) as u8;
        if progress != last {
            last = progress;
            emit_progress(app, voice_id, progress);
        }
    }
    file.flush().await.map_err(|e| e.to_string())?;
    file.sync_all().await.map_err(|e| e.to_string())?;
    drop(file);
    if decode(partial).is_none() {
        return Err("The downloaded file is not playable audio".to_string());
    }
    Ok(())
}

pub async fn download_voice(app: &AppHandle, voice_id: &str) -> Result<(), String> {
    let entry = catalog()
        .into_iter()
        .find(|voice| voice.id == voice_id)
        .ok_or_else(|| "Unknown voice".to_string())?;
    let url = entry
        .url
        .filter(|_| !entry.bundled)
        .ok_or_else(|| "This voice is already included".to_string())?;
    let _slot = DownloadSlot::claim(voice_id)
        .ok_or_else(|| "This voice is already downloading".to_string())?;
    let dir = voices_dir();
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    require_managed(&[&dir])?;
    clear_stale_parts(&dir, &entry.filename);
    let target = dir.join(&entry.filename);
    let partial = dir.join(format!(
        "{}.{}.part",
        entry.filename,
        crate::settings::unique_tag()
    ));
    let expected_bytes = entry.size_kb as u64 * 1024;
    let result = fetch_voice(app, voice_id, &url, expected_bytes, &partial)
        .await
        .and_then(|_| fs::rename(&partial, &target).map_err(|e| e.to_string()));
    match result {
        Ok(()) => {
            emit_progress(app, voice_id, 100);
            Ok(())
        }
        Err(error) => {
            let _ = fs::remove_file(&partial);
            Err(error)
        }
    }
}

pub fn import_custom_voice(source: &Path, name: &str, kind: &str) -> Result<CustomVoice, String> {
    import_custom_voice_into(&voices_dir(), source, name, kind)
}

fn copy_capped(source: &Path, target: &Path) -> Result<bool, String> {
    if !is_local_path(source) {
        return Err("Network paths are not supported for voice import".to_string());
    }
    let reader = File::open(source).map_err(|e| e.to_string())?;
    let mut writer = match File::create_new(target) {
        Ok(file) => file,
        Err(error) => return Err(error.to_string()),
    };
    let copy_result = (|| -> Result<(), String> {
        let copied = std::io::copy(&mut reader.take(MAX_VOICE_BYTES + 1), &mut writer)
            .map_err(|e| e.to_string())?;
        if copied > MAX_VOICE_BYTES {
            return Err("The file is larger than 50 MB".to_string());
        }
        writer.sync_all().map_err(|e| e.to_string())
    })();
    if let Err(error) = copy_result {
        drop(writer);
        let _ = fs::remove_file(target);
        return Err(error);
    }
    Ok(true)
}

fn import_custom_voice_into(
    root: &Path,
    source: &Path,
    name: &str,
    kind: &str,
) -> Result<CustomVoice, String> {
    if !VOICE_KINDS.contains(&kind) {
        return Err("The voice kind must be regular, fajr or dua".to_string());
    }
    if !is_local_path(source) {
        return Err("Network paths are not supported for voice import".to_string());
    }
    let extension = source
        .extension()
        .and_then(|ext| ext.to_str())
        .map(str::to_lowercase)
        .filter(|ext| VOICE_EXTENSIONS.contains(&ext.as_str()))
        .ok_or_else(|| "Only MP3, WAV, OGG and FLAC files can be imported".to_string())?;
    let dir = root.join("custom");
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    require_managed(&[root, &dir])?;
    let id = format!(
        "custom_{}_{}",
        chrono::Utc::now().timestamp_millis(),
        crate::settings::next_sequence()
    );
    let target = dir.join(format!("{id}.{extension}"));
    let created = copy_capped(source, &target)?;
    if created && decode(&target).is_none() {
        let _ = fs::remove_file(&target);
        return Err("This file is not playable audio".to_string());
    }
    let label: String = match name.trim() {
        "" => source
            .file_stem()
            .map(|stem| stem.to_string_lossy().into_owned())
            .unwrap_or_else(|| "Custom voice".to_string()),
        given => given.to_string(),
    };
    Ok(CustomVoice {
        id,
        name: label.chars().take(80).collect(),
        kind: kind.to_string(),
        file_path: path_text(&target),
    })
}

fn remove_inside(dir: &Path, path: &Path) -> Result<(), String> {
    if path.parent() != Some(dir) {
        return Ok(());
    }
    match fs::remove_file(path) {
        Err(error) if error.kind() != std::io::ErrorKind::NotFound => Err(error.to_string()),
        _ => Ok(()),
    }
}

pub fn delete_voice(settings: &mut AppSettings, voice_id: &str) -> Result<(), String> {
    delete_voice_in(&voices_dir(), settings, voice_id)
}

fn delete_voice_in(dir: &Path, settings: &mut AppSettings, voice_id: &str) -> Result<(), String> {
    require_managed(&[dir, &dir.join("custom")])?;
    if let Some(index) = settings
        .custom_voices
        .iter()
        .position(|voice| voice.id == voice_id)
    {
        let voice = settings.custom_voices.remove(index);
        remove_inside(&dir.join("custom"), Path::new(&voice.file_path))?;
    } else {
        let entry = catalog()
            .into_iter()
            .find(|voice| voice.id == voice_id)
            .ok_or_else(|| "Unknown voice".to_string())?;
        if entry.bundled {
            return Err("Included voices cannot be deleted".to_string());
        }
        remove_inside(dir, &dir.join(&entry.filename))?;
    }
    let defaults = AppSettings::default();
    if settings.regular_voice_id == voice_id {
        settings.regular_voice_id = defaults.regular_voice_id;
    }
    if settings.fajr_voice_id == voice_id {
        settings.fajr_voice_id = defaults.fajr_voice_id;
    }
    if settings.dua_voice_id == voice_id {
        settings.dua_voice_id = defaults.dua_voice_id;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_dir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("nida-audio-{}-{}", std::process::id(), name));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn bundled(filename: &str) -> PathBuf {
        bundled_file(None, filename).unwrap_or_else(|| panic!("{filename} is missing"))
    }

    #[test]
    fn every_included_voice_decodes_with_a_length() {
        let voices = catalog();
        assert_eq!(voices.len(), 25);
        let included: Vec<_> = voices.iter().filter(|voice| voice.bundled).collect();
        assert_eq!(included.len(), 9);
        for voice in included {
            let decoder = decode(&bundled(&voice.filename))
                .unwrap_or_else(|| panic!("{} does not decode", voice.filename));
            assert!(
                decoder.take(4000).count() == 4000,
                "{} is too short",
                voice.filename
            );
        }
        let seconds = measure_seconds(&bundled("dua_after_adhan.mp3"));
        assert!((10..600).contains(&seconds), "the dua reports {seconds} s");
        for voice in voices.iter().filter(|voice| !voice.bundled) {
            assert!(
                voice
                    .url
                    .as_deref()
                    .is_some_and(|url| url.starts_with("https://"))
            );
        }
    }

    fn silent_wav(path: &Path, millis: u32) {
        let rate = 8000u32;
        let data = rate * millis / 1000 * 2;
        let mut bytes = Vec::new();
        bytes.extend_from_slice(b"RIFF");
        bytes.extend_from_slice(&(36 + data).to_le_bytes());
        bytes.extend_from_slice(b"WAVEfmt ");
        bytes.extend_from_slice(&16u32.to_le_bytes());
        bytes.extend_from_slice(&1u16.to_le_bytes());
        bytes.extend_from_slice(&1u16.to_le_bytes());
        bytes.extend_from_slice(&rate.to_le_bytes());
        bytes.extend_from_slice(&(rate * 2).to_le_bytes());
        bytes.extend_from_slice(&2u16.to_le_bytes());
        bytes.extend_from_slice(&16u16.to_le_bytes());
        bytes.extend_from_slice(b"data");
        bytes.extend_from_slice(&data.to_le_bytes());
        bytes.resize(bytes.len() + data as usize, 0);
        fs::write(path, bytes).unwrap();
    }

    fn wait_until_silent(audio: &AudioHandle, limit: Duration) -> bool {
        let start = Instant::now();
        while audio.is_playing() {
            if start.elapsed() > limit {
                return false;
            }
            std::thread::sleep(Duration::from_millis(20));
        }
        true
    }

    #[test]
    fn worker_plays_a_file_then_its_follow_up_then_stops() {
        if std::env::var_os("CI").is_some() || OutputStream::try_default().is_err() {
            return;
        }
        let dir = temp_dir("worker");
        let first = dir.join("first.wav");
        let second = dir.join("second.wav");
        silent_wav(&first, 1200);
        silent_wav(&second, 1200);
        let seen = Arc::new(Mutex::new(Vec::<AudioPlaybackState>::new()));
        let record = seen.clone();
        let audio = spawn(move |state| crate::lock(&record).push(state.clone()));

        let start = Instant::now();
        audio.play_file(
            first,
            0,
            0,
            Some(second),
            AudioPlaybackState {
                voice_name: Some("Test".to_string()),
                is_test: true,
                ..AudioPlaybackState::default()
            },
        );
        assert!(audio.is_playing());
        std::thread::sleep(Duration::from_millis(1700));
        assert!(audio.is_playing(), "the follow-up did not start");
        assert!(wait_until_silent(&audio, Duration::from_secs(5)));
        assert!(start.elapsed() > Duration::from_millis(2200));

        let states = crate::lock(&seen).clone();
        let opening = states.first().unwrap();
        assert!(opening.is_playing && opening.is_test);
        assert_eq!(opening.duration_seconds, 1);
        assert_eq!(opening.voice_name.as_deref(), Some("Test"));
        assert!(states.iter().any(|state| state.elapsed_seconds == 1));
        assert!(!states.last().unwrap().is_playing);
        assert_eq!(audio.state().voice_name, None);

        audio.play_chime(0, AudioPlaybackState::default());
        let chime_deadline = Instant::now() + Duration::from_secs(2);
        while Instant::now() < chime_deadline && audio.state().duration_seconds != 3 {
            std::thread::sleep(Duration::from_millis(30));
        }
        assert!(audio.is_playing());
        assert_eq!(audio.state().duration_seconds, 3);
        audio.stop();
        assert!(wait_until_silent(&audio, Duration::from_secs(1)));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn missing_file_falls_back_to_the_chime() {
        if std::env::var_os("CI").is_some() || OutputStream::try_default().is_err() {
            return;
        }
        let audio = spawn(|_| {});
        audio.play_file(
            PathBuf::from("Z:/nida/no-such-file.mp3"),
            0,
            3,
            None,
            AudioPlaybackState::default(),
        );
        let chime_deadline = Instant::now() + Duration::from_secs(2);
        while Instant::now() < chime_deadline && audio.state().duration_seconds != 3 {
            std::thread::sleep(Duration::from_millis(30));
        }
        assert!(audio.is_playing());
        assert_eq!(audio.state().duration_seconds, 3);
        audio.stop();
        assert!(wait_until_silent(&audio, Duration::from_secs(1)));
    }

    #[test]
    fn default_voices_resolve_to_files() {
        let settings = AppSettings::default();
        for id in [
            &settings.regular_voice_id,
            &settings.fajr_voice_id,
            &settings.dua_voice_id,
        ] {
            let (voice, path) = resolve_voice(None, &settings, id).unwrap();
            assert!(path.is_file());
            assert!(voice.bundled && voice.downloaded && !voice.custom);
        }
        assert!(resolve_voice(None, &settings, "missing_voice").is_none());
    }

    #[test]
    fn gain_ramps_in_and_out() {
        let fade = Duration::from_secs(3);
        assert_eq!(gain_at(Duration::ZERO, fade, None), 0.0);
        assert!((gain_at(Duration::from_millis(1500), fade, None) - 0.5).abs() < 0.01);
        assert_eq!(gain_at(Duration::from_secs(4), fade, None), 1.0);
        assert_eq!(gain_at(Duration::from_secs(1), Duration::ZERO, None), 1.0);
        let end = Some(TAKBEER_LENGTH);
        assert_eq!(gain_at(Duration::from_secs(5), Duration::ZERO, end), 1.0);
        assert!((gain_at(Duration::from_secs(11), Duration::ZERO, end) - 0.5).abs() < 0.01);
        assert_eq!(gain_at(Duration::from_secs(13), Duration::ZERO, end), 0.0);
    }

    #[test]
    fn custom_voice_import_and_delete() {
        let dir = temp_dir("voices");
        let custom = dir.join("custom");
        let source = bundled("dua_after_adhan.mp3");

        assert!(import_custom_voice_into(&dir, &source, "Mine", "other").is_err());
        let text = dir.join("notes.txt");
        fs::write(&text, "hello").unwrap();
        assert!(import_custom_voice_into(&dir, &text, "Mine", "regular").is_err());
        let fake = dir.join("fake.mp3");
        fs::write(&fake, "this is not audio").unwrap();
        assert!(import_custom_voice_into(&dir, &fake, "Mine", "regular").is_err());
        assert_eq!(fs::read_dir(&custom).unwrap().count(), 0);

        let voice = import_custom_voice_into(&dir, &source, "  ", "dua").unwrap();
        assert_eq!(voice.name, "dua_after_adhan");
        assert!(Path::new(&voice.file_path).is_file());
        assert_eq!(Path::new(&voice.file_path).parent(), Some(custom.as_path()));
        let twin = import_custom_voice_into(&dir, &source, "Twin", "dua").unwrap();
        assert_ne!(twin.id, voice.id);
        assert_ne!(twin.file_path, voice.file_path);
        fs::remove_file(&twin.file_path).unwrap();

        let mut settings = AppSettings::default();
        settings.dua_voice_id = voice.id.clone();
        settings.custom_voices.push(voice.clone());
        let listed = list_voices_in(&dir, None, &settings);
        assert_eq!(listed.len(), 26);
        assert!(listed.last().unwrap().custom && listed.last().unwrap().downloaded);

        delete_voice_in(&dir, &mut settings, &voice.id).unwrap();
        assert!(!Path::new(&voice.file_path).exists());
        assert!(settings.custom_voices.is_empty());
        assert_eq!(settings.dua_voice_id, "dua_after_adhan");
        assert!(source.is_file());
        assert!(delete_voice_in(&dir, &mut settings, "makkah_ali_mulla").is_err());
        assert!(delete_voice_in(&dir, &mut settings, "no_such_voice").is_err());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn a_voice_downloads_once_at_a_time() {
        let first = DownloadSlot::claim("slot_test_voice");
        assert!(first.is_some());
        assert!(DownloadSlot::claim("slot_test_voice").is_none());
        assert!(DownloadSlot::claim("slot_test_other").is_some());
        drop(first);
        assert!(DownloadSlot::claim("slot_test_voice").is_some());
    }

    #[test]
    fn stale_partial_downloads_are_cleared_for_one_voice_only() {
        let dir = temp_dir("parts");
        for name in ["a.mp3.1.0.part", "a.mp3.part", "a.mp3", "b.mp3.1.0.part"] {
            fs::write(dir.join(name), "x").unwrap();
        }
        clear_stale_parts(&dir, "a.mp3");
        let mut left: Vec<String> = fs::read_dir(&dir)
            .unwrap()
            .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
            .collect();
        left.sort();
        assert_eq!(left, vec!["a.mp3", "b.mp3.1.0.part"]);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn oversized_sources_are_cut_off_and_removed() {
        let dir = temp_dir("capped");
        let source = dir.join("big.bin");
        let file = File::create(&source).unwrap();
        file.set_len(MAX_VOICE_BYTES + 1).unwrap();
        drop(file);
        let target = dir.join("copy.bin");
        assert_eq!(
            copy_capped(&source, &target),
            Err("The file is larger than 50 MB".to_string())
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[cfg(windows)]
    #[test]
    fn redirected_voice_folders_are_rejected() {
        let dir = temp_dir("junction");
        let real = dir.join("real");
        let elsewhere = dir.join("elsewhere");
        fs::create_dir_all(&real).unwrap();
        fs::create_dir_all(&elsewhere).unwrap();
        let link = real.join("custom");
        let made = std::process::Command::new("cmd")
            .args(["/C", "mklink", "/J"])
            .arg(&link)
            .arg(&elsewhere)
            .output()
            .is_ok_and(|output| output.status.success());
        if !made {
            let _ = fs::remove_dir_all(&dir);
            return;
        }
        assert!(is_redirected(&link));
        assert!(!is_redirected(&real));
        assert!(!is_redirected(&dir.join("missing")));

        let source = bundled("dua_after_adhan.mp3");
        assert!(import_custom_voice_into(&real, &source, "Mine", "dua").is_err());
        assert_eq!(fs::read_dir(&elsewhere).unwrap().count(), 0);

        let kept = elsewhere.join("custom_1.mp3");
        fs::write(&kept, "keep").unwrap();
        let mut settings = AppSettings::default();
        settings.custom_voices.push(CustomVoice {
            id: "custom_1".to_string(),
            name: "Redirected".to_string(),
            kind: "regular".to_string(),
            file_path: path_text(&link.join("custom_1.mp3")),
        });
        assert!(delete_voice_in(&real, &mut settings, "custom_1").is_err());
        assert!(kept.is_file());
        assert_eq!(settings.custom_voices.len(), 1);
        let _ = fs::remove_dir(&link);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn delete_never_touches_files_outside_the_voices_folder() {
        let dir = temp_dir("outside");
        let outside = dir.join("keep.mp3");
        fs::write(&outside, "keep").unwrap();
        let mut settings = AppSettings::default();
        settings.custom_voices.push(CustomVoice {
            id: "custom_1".to_string(),
            name: "Outside".to_string(),
            kind: "regular".to_string(),
            file_path: path_text(&outside),
        });
        delete_voice_in(&dir.join("voices"), &mut settings, "custom_1").unwrap();
        assert!(outside.is_file());
        assert!(settings.custom_voices.is_empty());
        let _ = fs::remove_dir_all(&dir);
    }
}
