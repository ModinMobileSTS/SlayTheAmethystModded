package optispire.patches;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpirePostfixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import optispire.framestudio.FrameStudioLazyRuntime;

/**
 * Optional patches for {@code com.sts1.framestudio} SFF v2 sprite banks.
 *
 * <p>Intercepts {@code SffReader.read(FileHandle)} to build an indexed, disk-backed lazy
 * {@code SffProject} without eagerly decoding hundreds of frames into permanent native
 * {@link Pixmap} instances at startup, and routes {@code SpriteFrame} texture/pixmap/dimension
 * operations through {@link FrameStudioLazyRuntime}'s bounded LRU cache.
 */
public final class FrameStudioLazySffPatches {
    private static final String SFF_READER_CLASS = "com.sts1.framestudio.format.SffReader";
    private static final String SPRITE_FRAME_CLASS = "com.sts1.framestudio.model.SpriteFrame";

    private FrameStudioLazySffPatches() {
    }

    @SpirePatch2(
            cls = SFF_READER_CLASS,
            method = "read",
            paramtypez = { FileHandle.class },
            optional = true
    )
    public static class SffReaderReadPatch {
        @SpirePrefixPatch
        public static SpireReturn<Object> prefix(Object[] __args) {
            if (!FrameStudioLazyRuntime.isEnabled()
                    || __args == null
                    || __args.length == 0
                    || !(__args[0] instanceof FileHandle)) {
                return SpireReturn.Continue();
            }
            Object lazyResult = FrameStudioLazyRuntime.tryReadLazy(
                    (FileHandle) __args[0],
                    FrameStudioLazySffPatches.class.getClassLoader()
            );
            if (lazyResult != null) {
                return SpireReturn.Return(lazyResult);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "getWidth",
            optional = true
    )
    public static class SpriteFrameGetWidthPatch {
        @SpirePrefixPatch
        public static SpireReturn<Integer> prefix(Object __instance) {
            Integer width = FrameStudioLazyRuntime.tryGetWidth(__instance);
            return width != null ? SpireReturn.Return(width) : SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "getHeight",
            optional = true
    )
    public static class SpriteFrameGetHeightPatch {
        @SpirePrefixPatch
        public static SpireReturn<Integer> prefix(Object __instance) {
            Integer height = FrameStudioLazyRuntime.tryGetHeight(__instance);
            return height != null ? SpireReturn.Return(height) : SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "getTexture",
            optional = true
    )
    public static class SpriteFrameGetTexturePatch {
        @SpirePrefixPatch
        public static SpireReturn<Texture> prefix(Object __instance) {
            Texture texture = FrameStudioLazyRuntime.tryGetTexture(__instance);
            return texture != null ? SpireReturn.Return(texture) : SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "getPixmap",
            optional = true
    )
    public static class SpriteFrameGetPixmapPatch {
        @SpirePrefixPatch
        public static SpireReturn<Pixmap> prefix(Object __instance) {
            Pixmap pixmap = FrameStudioLazyRuntime.tryGetPixmap(__instance);
            return pixmap != null ? SpireReturn.Return(pixmap) : SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "getThumbnailTexture",
            paramtypez = { int.class },
            optional = true
    )
    public static class SpriteFrameGetThumbnailTexturePatch {
        @SpirePrefixPatch
        public static SpireReturn<Texture> prefix(Object __instance, Object[] __args) {
            if (__args == null || __args.length == 0 || !(__args[0] instanceof Number)) {
                return SpireReturn.Continue();
            }
            Texture texture = FrameStudioLazyRuntime.tryGetThumbnailTexture(
                    __instance,
                    ((Number) __args[0]).intValue()
            );
            return texture != null ? SpireReturn.Return(texture) : SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "copy",
            paramtypez = { int.class },
            optional = true
    )
    public static class SpriteFrameCopyPatch {
        @SpirePrefixPatch
        public static SpireReturn<Object> prefix(Object __instance, Object[] __args) {
            if (__args == null || __args.length == 0 || !(__args[0] instanceof Number)) {
                return SpireReturn.Continue();
            }
            Object copied = FrameStudioLazyRuntime.tryCopy(
                    __instance,
                    ((Number) __args[0]).intValue()
            );
            return copied != null ? SpireReturn.Return(copied) : SpireReturn.Continue();
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "setNearestFilter",
            paramtypez = { boolean.class },
            optional = true
    )
    public static class SpriteFrameSetNearestFilterPatch {
        @SpirePostfixPatch
        public static void postfix(Object __instance, Object[] __args) {
            if (__args == null || __args.length == 0 || !(__args[0] instanceof Boolean)) {
                return;
            }
            FrameStudioLazyRuntime.onSetNearestFilter(__instance, ((Boolean) __args[0]).booleanValue());
        }
    }

    @SpirePatch2(
            cls = SPRITE_FRAME_CLASS,
            method = "dispose",
            optional = true
    )
    public static class SpriteFrameDisposePatch {
        @SpirePrefixPatch
        public static SpireReturn<Void> prefix(Object __instance) {
            return FrameStudioLazyRuntime.tryDispose(__instance)
                    ? SpireReturn.Return()
                    : SpireReturn.Continue();
        }
    }
}
