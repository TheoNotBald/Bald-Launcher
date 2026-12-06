package bl.event.events;

/** Posted at the start of every game-render frame, before the camera is built. */
public final class FrameEvent {

    public final long nanos;

    public FrameEvent(long nanos) {
        this.nanos = nanos;
    }
}
