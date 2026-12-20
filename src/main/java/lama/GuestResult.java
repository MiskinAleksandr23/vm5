package lama;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

@ExportLibrary(InteropLibrary.class)
final class GuestResult implements TruffleObject {
    private static final GuestResult EMPTY = new GuestResult();

    private GuestResult() {}

    static Object export(Object value) {
        if (value instanceof Long) return value;
        if (value instanceof StringBuilder text) return text.toString();
        return EMPTY;
    }

    @ExportMessage boolean isNull() { return true; }
}
