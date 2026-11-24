package optispire;

import org.junit.Test;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.utils.GdxNativesLoader;

import static org.junit.Assert.*;

/** Raw staging memory may only reach the uploader if the decoder supplies every byte. */
public class ReadyUploadValidationTest {
    @Test public void rejectsPartialOverlongAndInvalidLayoutsBeforeNativeAllocation() {
        for (int[] layout : new int[][]{
                {2, 2, 4, 15}, {2, 2, 3, 13}, {2, 2, 1, 4}, {0, 1, 4, 0},
                {Integer.MAX_VALUE, Integer.MAX_VALUE, 4, 4}
        }) {
            PngTextureDecoder.Pixels pixels = new PngTextureDecoder.Pixels(
                    layout[0], layout[1], layout[2], new byte[layout[3]]);
            try {
                pixels.stageNative(null);
                fail("Invalid raw pixel layout accepted");
            } catch (IllegalArgumentException expected) {
                assertEquals("Expected a complete decoded RGB/RGBA page", expected.getMessage());
            } finally { pixels.close(); }
        }
    }

    @Test public void completeNativePageHasOneOwnerDuringCancellationAndTransfer() {
        GdxNativesLoader.load();
        byte[] expected = {1,2,3,4, 5,6,7,8};
        FileHandle key = new FileHandle("ownership.png");
        PngTextureDecoder.Pixels canceled = new PngTextureDecoder.Pixels(2, 1, 4, expected.clone());
        canceled.stageNative(key);
        canceled.close();
        canceled.close();
        try { canceled.takeUploadPixmap(); fail("Canceled native page escaped"); }
        catch (IllegalStateException expectedFailure) { }

        PngTextureDecoder.Pixels ready = new PngTextureDecoder.Pixels(2, 1, 4, expected.clone());
        ready.stageNative(key);
        Pixmap owner = ready.takeUploadPixmap();
        try {
            ready.close(); // Owner may still be uploaded after queue record/lease release.
            byte[] actual = new byte[8];
            owner.getPixels().duplicate().get(actual);
            assertArrayEquals(expected, actual);
            try { ready.takeUploadPixmap(); fail("Transferred the same page twice"); }
            catch (IllegalStateException expectedFailure) { }
        } finally { owner.dispose(); }
    }
}
