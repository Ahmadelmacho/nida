#[cfg(windows)]
mod platform {
    use std::ptr::{null, null_mut};
    use std::sync::OnceLock;
    use std::sync::atomic::{AtomicU32, Ordering};
    use windows_sys::Win32::Foundation::{HWND, LPARAM, LRESULT, WPARAM};
    use windows_sys::Win32::Media::Audio::{PlaySoundW, SND_ALIAS, SND_ASYNC, SND_NODEFAULT};
    use windows_sys::Win32::System::Diagnostics::Debug::MessageBeep;
    use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows_sys::Win32::UI::Shell::{
        QUNS_BUSY, QUNS_PRESENTATION_MODE, QUNS_RUNNING_D3D_FULL_SCREEN,
        SHQueryUserNotificationState, ShellExecuteW,
    };
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        CreateWindowExW, DefWindowProcW, DispatchMessageW, GetMessageW, MB_OK, MSG, RegisterClassW,
        RegisterWindowMessageW, SW_SHOWNORMAL, TranslateMessage, WNDCLASSW, WS_EX_TOOLWINDOW,
        WS_POPUP,
    };

    const SHELL_EXECUTE_FAILED_MAX: isize = 32;

    static TASKBAR_CREATED: AtomicU32 = AtomicU32::new(0);
    static CALLBACK: OnceLock<Box<dyn Fn() + Send + Sync>> = OnceLock::new();

    fn wide(text: &str) -> Vec<u16> {
        text.encode_utf16().chain(std::iter::once(0)).collect()
    }

    pub fn is_fullscreen_busy() -> bool {
        let mut state = 0;
        let result = unsafe { SHQueryUserNotificationState(&mut state) };
        result >= 0
            && matches!(
                state,
                QUNS_BUSY | QUNS_RUNNING_D3D_FULL_SCREEN | QUNS_PRESENTATION_MODE
            )
    }

    pub fn play_system_notification_sound() {
        let alias = wide("Notification.Default");
        unsafe {
            if PlaySoundW(
                alias.as_ptr(),
                null_mut(),
                SND_ALIAS | SND_ASYNC | SND_NODEFAULT,
            ) == 0
            {
                MessageBeep(MB_OK);
            }
        }
    }

    pub fn open_url(url: &str) -> Result<(), String> {
        let verb = wide("open");
        let target = wide(url);
        let result = unsafe {
            ShellExecuteW(
                null_mut(),
                verb.as_ptr(),
                target.as_ptr(),
                null(),
                null(),
                SW_SHOWNORMAL,
            )
        };
        if result as isize > SHELL_EXECUTE_FAILED_MAX {
            Ok(())
        } else {
            Err("Windows could not open the link".to_string())
        }
    }

    unsafe extern "system" fn window_proc(
        hwnd: HWND,
        message: u32,
        wparam: WPARAM,
        lparam: LPARAM,
    ) -> LRESULT {
        let taskbar_created = TASKBAR_CREATED.load(Ordering::Relaxed);
        if taskbar_created != 0 && message == taskbar_created {
            if let Some(callback) = CALLBACK.get() {
                callback();
            }
            return 0;
        }
        unsafe { DefWindowProcW(hwnd, message, wparam, lparam) }
    }

    fn listen() {
        let class_name = wide("NidaTaskbarListener");
        let taskbar_created = wide("TaskbarCreated");
        unsafe {
            let instance = GetModuleHandleW(null());
            let class = WNDCLASSW {
                style: 0,
                lpfnWndProc: Some(window_proc),
                cbClsExtra: 0,
                cbWndExtra: 0,
                hInstance: instance,
                hIcon: null_mut(),
                hCursor: null_mut(),
                hbrBackground: null_mut(),
                lpszMenuName: null(),
                lpszClassName: class_name.as_ptr(),
            };
            if RegisterClassW(&class) == 0 {
                return;
            }
            TASKBAR_CREATED.store(
                RegisterWindowMessageW(taskbar_created.as_ptr()),
                Ordering::Relaxed,
            );
            let hwnd = CreateWindowExW(
                WS_EX_TOOLWINDOW,
                class_name.as_ptr(),
                class_name.as_ptr(),
                WS_POPUP,
                0,
                0,
                0,
                0,
                null_mut(),
                null_mut(),
                instance,
                null(),
            );
            if hwnd.is_null() {
                return;
            }
            let mut message: MSG = std::mem::zeroed();
            while GetMessageW(&mut message, null_mut(), 0, 0) > 0 {
                TranslateMessage(&message);
                DispatchMessageW(&message);
            }
        }
    }

    pub fn watch_taskbar_created<F>(callback: F)
    where
        F: Fn() + Send + Sync + 'static,
    {
        if CALLBACK.set(Box::new(callback)).is_err() {
            return;
        }
        let _ = std::thread::Builder::new()
            .name("nida-taskbar".to_string())
            .spawn(listen);
    }
}

#[cfg(not(windows))]
mod platform {
    pub fn is_fullscreen_busy() -> bool {
        false
    }

    pub fn play_system_notification_sound() {}

    pub fn open_url(url: &str) -> Result<(), String> {
        let opener = if cfg!(target_os = "macos") {
            "open"
        } else {
            "xdg-open"
        };
        std::process::Command::new(opener)
            .arg(url)
            .spawn()
            .map(|_| ())
            .map_err(|e| e.to_string())
    }

    pub fn watch_taskbar_created<F>(_callback: F)
    where
        F: Fn() + Send + Sync + 'static,
    {
    }
}

pub use platform::{
    is_fullscreen_busy, open_url, play_system_notification_sound, watch_taskbar_created,
};

#[cfg(test)]
mod tests {
    #[test]
    fn fullscreen_query_returns_without_a_crash() {
        let _ = super::is_fullscreen_busy();
    }
}
