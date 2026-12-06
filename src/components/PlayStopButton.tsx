interface PlayStopButtonProps {
  playing: boolean;
  label: string;
  disabled?: boolean;
  onToggle: () => void;
}

const PLAY_SHAPE = 'M8 5.5 L19 12 L19 12 L8 18.5 Z';
const STOP_SHAPE = 'M7 7 L17 7 L17 17 L7 17 Z';

export function PlayStopButton({ playing, label, disabled = false, onToggle }: PlayStopButtonProps) {
  return (
    <button
      type="button"
      className="play-stop"
      data-playing={playing}
      aria-label={label}
      disabled={disabled}
      onClick={onToggle}
    >
      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
        <path d={playing ? STOP_SHAPE : PLAY_SHAPE} />
      </svg>
    </button>
  );
}
