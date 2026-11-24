package optispire.patches;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.GLTexture;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.ResourceLifecycleTimings;
import com.badlogic.gdx.graphics.g2d.Gdx2DPixmap;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;
import javassist.expr.NewExpr;
import java.io.IOException;
import java.nio.Buffer;

/** Measure original calls, including failures; the outer upload span includes conversion and diagnostics. */
public final class TextureStageTimings {
    @SpirePatch2(clz = Pixmap.class, method = "<ctor>", paramtypez = {FileHandle.class})
    public static class FilePixmap {
        @SpireInstrumentPatch public static ExprEditor instrument() {
            return new ExprEditor() {
                public void edit(MethodCall call) throws CannotCompileException {
                    if (call.getClassName().equals(FileHandle.class.getName()) && call.getMethodName().equals("readBytes"))
                        call.replace("{ $_ = optispire.patches.TextureStageTimings.read($0); }");
                }
                public void edit(NewExpr expr) throws CannotCompileException {
                    if (expr.getClassName().equals(Gdx2DPixmap.class.getName()) && expr.getSignature().equals("([BIII)V"))
                        expr.replace("{ $_ = optispire.patches.TextureStageTimings.decode(file, $$); }");
                }
            };
        }
    }

    @SpirePatch2(clz = GLTexture.class, method = "uploadImageDataImpl")
    public static class BaseLevelUpload {
        @SpireInstrumentPatch public static ExprEditor instrument() {
            return new ExprEditor() {
                public void edit(MethodCall call) throws CannotCompileException {
                    if (call.getClassName().equals(GL20.class.getName()) && call.getMethodName().equals("glTexImage2D"))
                        call.replace("{ optispire.patches.TextureStageTimings.upload($0, sourcePath, $$); }");
                }
            };
        }
    }

    public static byte[] read(FileHandle file) {
        if (!ResourceLifecycleTimings.ENABLED) return file.readBytes();
        long t = ResourceLifecycleTimings.begin("texture_stage", "read", file.path(), "native-source");
        byte[] bytes = null;
        try { return bytes = file.readBytes(); }
        finally { ResourceLifecycleTimings.end(t, -1, bytes == null ? 0 : bytes.length, bytes != null); }
    }
    public static Gdx2DPixmap decode(FileHandle file, byte[] bytes, int offset, int length, int format) throws IOException {
        if (!ResourceLifecycleTimings.ENABLED) return new Gdx2DPixmap(bytes, offset, length, format);
        long t = ResourceLifecycleTimings.begin("texture_stage", "decode", file.path(), "native");
        boolean ok = false;
        try {
            Gdx2DPixmap p = new Gdx2DPixmap(bytes, offset, length, format);
            ok = true;
            return p;
        } finally { ResourceLifecycleTimings.end(t, -1, length, ok); }
    }
    public static void upload(GL20 gl, String key, int target, int level, int internal, int w, int h,
                              int border, int format, int type, Buffer pixels) {
        long t = ResourceLifecycleTimings.ENABLED ? ResourceLifecycleTimings.begin("texture_stage", "gl_upload", key, "glTexImage2D") : 0L;
        boolean ok = false;
        try {
            gl.glTexImage2D(target, level, internal, w, h, border, format, type, pixels);
            ok = true;
        } finally { if (t != 0L) ResourceLifecycleTimings.end(t, -1, -1, ok); }
    }
}
