package com.sts1.framestudio.model;

import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;

import java.util.HashMap;
import java.util.Map;

/** Test-only mirror of FrameStudio's SpriteFrame matching exact field/method layout. */
public final class SpriteFrame {
    public static int originalGetWidthCalls;
    public static int originalGetHeightCalls;
    public static int originalGetTextureCalls;
    public static int originalGetPixmapCalls;
    public static int originalDisposeCalls;

    private int imageId;
    private final Pixmap pixmap;
    private final String sourceName;
    private int originX;
    private int originY;
    private boolean nearestFilter;
    private Texture texture;
    private final Map<Integer, Texture> thumbnails = new HashMap<Integer, Texture>();

    public SpriteFrame(int imageId, Pixmap pixmap, String sourceName, int originX, int originY) {
        if (pixmap == null) {
            throw new IllegalArgumentException("pixmap == null");
        }
        this.imageId = imageId;
        this.pixmap = pixmap;
        this.sourceName = sourceName == null ? "" : sourceName;
        this.originX = originX;
        this.originY = originY;
    }

    public int getImageId() {
        return imageId;
    }

    public String getSourceName() {
        return sourceName;
    }

    public int getOriginX() {
        return originX;
    }

    public int getOriginY() {
        return originY;
    }

    public void setOrigin(int x, int y) {
        this.originX = x;
        this.originY = y;
    }

    public boolean isNearestFilter() {
        return nearestFilter;
    }

    public void setNearestFilter(boolean nearestFilter) {
        this.nearestFilter = nearestFilter;
    }

    public Pixmap getPixmap() {
        originalGetPixmapCalls++;
        return pixmap;
    }

    public int getWidth() {
        originalGetWidthCalls++;
        return 777;
    }

    public int getHeight() {
        originalGetHeightCalls++;
        return 888;
    }

    public Texture getTexture() {
        originalGetTextureCalls++;
        return texture;
    }

    public Texture getThumbnailTexture(int maxSize) {
        return thumbnails.get(Math.max(8, maxSize));
    }

    public SpriteFrame copy(int newImageId) {
        return new SpriteFrame(newImageId, pixmap, sourceName, originX, originY);
    }

    public void dispose() {
        originalDisposeCalls++;
        thumbnails.clear();
        texture = null;
    }
}
