package documind.exception;

public class AiBusyException extends RuntimeException {

    private final int status;

    private final long retryAfterSeconds;

    public AiBusyException(
            String message,
            int status,
            long retryAfterSeconds
    ) {

        super(message);

        this.status = status;

        this.retryAfterSeconds =
                Math.max(1, retryAfterSeconds);
    }

    public int getStatus() {

        return status;
    }

    public long getRetryAfterSeconds() {

        return retryAfterSeconds;
    }
}