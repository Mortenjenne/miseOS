package app.exceptions;

public class TooManyAttemptsException extends RuntimeException
{
    private final long retryAfterSeconds;

    public TooManyAttemptsException(long retryAfterSeconds)
    {
        super("Too many attempts. Try again in " + retryAfterSeconds + " seconds");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds()
    {
        return retryAfterSeconds;
    }
}
