package com.sts1.framestudio.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Test-only mirror of FrameStudio's SffProject for ModTheSpire patch verification. */
public final class SffProject {
    private final List<SpriteGroup> groups = new ArrayList<SpriteGroup>();
    private String sourcePath = "";

    public List<SpriteGroup> getGroups() {
        return groups;
    }

    public String getSourcePath() {
        return sourcePath;
    }

    public void setSourcePath(String sourcePath) {
        this.sourcePath = sourcePath == null ? "" : sourcePath;
    }

    public SpriteGroup addGroup(int id) {
        SpriteGroup group = new SpriteGroup(id);
        groups.add(group);
        sortGroups();
        return group;
    }

    public SpriteGroup findGroup(int id) {
        for (SpriteGroup group : groups) {
            if (group.getId() == id) {
                return group;
            }
        }
        return null;
    }

    public SpriteFrame findFrame(int groupId, int imageId) {
        SpriteGroup group = findGroup(groupId);
        return group == null ? null : group.findFrame(imageId);
    }

    public void sortGroups() {
        Collections.sort(groups, new Comparator<SpriteGroup>() {
            @Override
            public int compare(SpriteGroup a, SpriteGroup b) {
                return Integer.compare(a.getId(), b.getId());
            }
        });
    }

    public void clear() {
        for (SpriteGroup group : groups) {
            group.dispose();
        }
        groups.clear();
    }
}
