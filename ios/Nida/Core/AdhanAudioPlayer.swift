import AVFoundation
import Combine
import Foundation

@MainActor
final class AdhanAudioPlayer: NSObject, ObservableObject, AVAudioPlayerDelegate {
    @Published private(set) var state = AudioPlaybackState()

    private struct FollowUp {
        let url: URL
        let voiceId: String
        let voiceName: String
    }

    private var player: AVAudioPlayer?
    private var followUp: FollowUp?
    private var timer: Timer?
    private var volume: Float = 1
    private var prayer: PrayerId?

    @discardableResult
    func play(
        url: URL,
        voiceId: String,
        voiceName: String,
        prayer: PrayerId? = nil,
        volume: Int = 75,
        fadeInSeconds: Int = 3,
        duaURL: URL? = nil,
        duaVoiceId: String = "dua_after_adhan",
        duaVoiceName: String = "Dua After Adhan"
    ) -> Bool {
        stop()
        self.volume = Float(min(max(volume, 0), 100)) / 100
        self.prayer = prayer
        followUp = duaURL.map { FollowUp(url: $0, voiceId: duaVoiceId, voiceName: duaVoiceName) }
        return start(url: url, voiceId: voiceId, voiceName: voiceName, fadeInSeconds: fadeInSeconds)
    }

    func stop() {
        followUp = nil
        guard player != nil else { return }
        finish()
    }

    private func start(url: URL, voiceId: String, voiceName: String, fadeInSeconds: Int) -> Bool {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .default, options: [.duckOthers])
            try session.setActive(true)
            let next = try AVAudioPlayer(contentsOf: url)
            next.delegate = self
            next.prepareToPlay()
            if fadeInSeconds > 0 {
                next.volume = 0
                next.play()
                next.setVolume(volume, fadeDuration: TimeInterval(fadeInSeconds))
            } else {
                next.volume = volume
                next.play()
            }
            player = next
            state = AudioPlaybackState(
                isPlaying: true,
                voiceId: voiceId,
                voiceName: voiceName,
                prayerId: prayer,
                prayerName: prayer?.displayName,
                elapsedSeconds: 0,
                durationSeconds: Int(next.duration.rounded())
            )
            startTimer()
            return true
        } catch {
            finish()
            return false
        }
    }

    private func startTimer() {
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.tick()
            }
        }
    }

    private func tick() {
        guard let player else { return }
        let elapsed = Int(player.currentTime)
        if elapsed != state.elapsedSeconds {
            state.elapsedSeconds = elapsed
        }
    }

    private func finish() {
        timer?.invalidate()
        timer = nil
        player?.delegate = nil
        player?.stop()
        player = nil
        prayer = nil
        state = AudioPlaybackState()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func playbackEnded(_ finished: ObjectIdentifier) {
        guard let player, ObjectIdentifier(player) == finished else { return }
        guard let next = followUp else {
            finish()
            return
        }
        followUp = nil
        timer?.invalidate()
        player.delegate = nil
        self.player = nil
        _ = start(url: next.url, voiceId: next.voiceId, voiceName: next.voiceName, fadeInSeconds: 0)
    }

    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        let finished = ObjectIdentifier(player)
        Task { @MainActor in
            self.playbackEnded(finished)
        }
    }

    nonisolated func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        let finished = ObjectIdentifier(player)
        Task { @MainActor in
            self.playbackEnded(finished)
        }
    }
}
