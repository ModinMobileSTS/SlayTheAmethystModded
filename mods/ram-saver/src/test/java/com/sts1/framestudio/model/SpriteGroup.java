package com.sts1.framestudio.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Test-only mirror of FrameStudio's SpriteGroup for ModTheSpire patch verification. */
public final class SpriteGroup {
    private int id;
    private final List<SpriteFrame> frames = new ArrayList<SpriteFrame>();

    public SpriteGroup(int id) {
        this.id = id;
    }

    public int getId() {
        return id;
    }

    public List<SpriteFrame> getFrames() {
        return frames;
    }

    public void addFrame(SpriteFrame frame) {
        frames.add(frame);
        sortFrames();
    }

    public SpriteFrame findFrame(int imageId) {
        for (SpriteFrame frame : frames) {
            if (frame.getImageId() == imageId) {
                return frame;
            }
        }
        return null;
    }

    public void sortFrames() {
        Collections.sort(frames, new Comparator<SpriteFrame>() {
            @Override
            public int compare(SpriteFrame a, SpriteFrame b) {
                return Integer.compare(a.getImageId(), b.getImageId());
            }
        });
    }

    public void dispose() {
        for (SpriteFrame frame : frames) {
            frame.dispose();
        }
        frames.clear();
    }
}
