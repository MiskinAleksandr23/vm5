package lama;

import com.oracle.truffle.api.exception.AbstractTruffleException;

public final class LamaException extends AbstractTruffleException {
    public LamaException(String message) {
        super(message);
    }

    public LamaException(String message, Throwable cause) {
        super(message, cause, UNLIMITED_STACK_TRACE, null);
    }
}
