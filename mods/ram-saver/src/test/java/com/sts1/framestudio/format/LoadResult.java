package com.sts1.framestudio.format;

import java.util.ArrayList;
import java.util.List;

/** Test-only mirror of FrameStudio's LoadResult for ModTheSpire patch verification. */
public final class LoadResult<T> {
    public final T value;
    public final List<String> warnings = new ArrayList<String>();

    public LoadResult(T value) {
        this.value = value;
    }

    public void warn(String message) {
        if (message != null && !message.isEmpty()) {
            warnings.add(message);
        }
    }
}
