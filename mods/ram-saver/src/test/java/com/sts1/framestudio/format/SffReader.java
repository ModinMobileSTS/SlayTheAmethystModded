package com.sts1.framestudio.format;

import com.badlogic.gdx.files.FileHandle;
import com.sts1.framestudio.model.SffProject;

/** Test-only mirror of FrameStudio's SffReader for ModTheSpire patch verification. */
public final class SffReader {
    public static int eagerReadCalls;

    private SffReader() {
    }

    public static LoadResult<SffProject> read(FileHandle file) {
        eagerReadCalls++;
        SffProject project = new SffProject();
        if (file != null) {
            project.setSourcePath("eager:" + file.path());
        }
        return new LoadResult<SffProject>(project);
    }
}
