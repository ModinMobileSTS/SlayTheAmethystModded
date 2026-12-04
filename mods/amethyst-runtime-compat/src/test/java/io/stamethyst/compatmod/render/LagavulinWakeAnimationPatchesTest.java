package io.stamethyst.compatmod.render;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.esotericsoftware.spine.AnimationState;
import com.esotericsoftware.spine.AnimationStateData;
import com.esotericsoftware.spine.Skeleton;
import com.esotericsoftware.spine.SkeletonData;
import com.esotericsoftware.spine.SkeletonJson;
import com.esotericsoftware.spine.Skin;
import com.esotericsoftware.spine.Slot;
import com.esotericsoftware.spine.attachments.AttachmentLoader;
import com.esotericsoftware.spine.attachments.BoundingBoxAttachment;
import com.esotericsoftware.spine.attachments.MeshAttachment;
import com.esotericsoftware.spine.attachments.PathAttachment;
import com.esotericsoftware.spine.attachments.RegionAttachment;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class LagavulinWakeAnimationPatchesTest {

    private static final String LAGAVULIN_SKELETON_RESOURCE =
        "images/monsters/theBottom/lagavulin/skeleton.json";
    private static final float FRAME_DT = 1.0f / 60.0f;
    private static final String[] LEG_SLOTS = {
        "1B", "1C", "1F",
        "2B", "2C", "2F",
        "3B", "3C", "3F",
        "4B", "4C", "4F"
    };

    private static SkeletonData lagavulinData;

    @BeforeClass
    public static void loadLagavulinSkeletonData() throws IOException {
        byte[] jsonBytes = readResourceBytes(LAGAVULIN_SKELETON_RESOURCE);
        SkeletonJson reader = new SkeletonJson(new StubAttachmentLoader());
        lagavulinData = reader.readSkeletonData(new InMemoryFileHandle("skeleton.json", jsonBytes));
        assertNotNull("Expected Lagavulin skeleton.json in desktop.jar", lagavulinData);
    }

    @Test
    public void hitDuringComingOutDoesNotDropShellOrEye() {
        float[] hitTimes = { 0.0f, 0.05f, 0.25f, 0.50f, 0.56f, 0.60f, 0.70f, 0.75f, 0.85f };
        for (float hitTime : hitTimes) {
            Skeleton skeleton = new Skeleton(lagavulinData);
            AnimationState state = createLagavulinState();

            startAsleep(skeleton, state);
            startOpening(state);
            advance(skeleton, state, hitTime);

            AnimationState.TrackEntry beforeHit = state.getCurrent(0);
            AnimationState.TrackEntry queuedIdle = beforeHit.getNext();

            AnimationState.TrackEntry returnedHit = LagavulinWakeAnimationPatches.setHitAnimation(
                skeleton,
                state,
                0,
                "Hit",
                false
            );
            AnimationState.TrackEntry returnedIdle = LagavulinWakeAnimationPatches.addIdleAfterHitAnimation(
                state,
                0,
                "Idle_2",
                true,
                0.0f
            );

            assertSame("Coming_out should continue uninterrupted at t=" + hitTime, beforeHit, returnedHit);
            assertSame("Existing queued Idle_2 should not be duplicated at t=" + hitTime, queuedIdle, returnedIdle);
            assertNull("No extra Idle_2 should be chained after queued Idle_2", queuedIdle.getNext());

            advance(skeleton, state, 2.0f);

            assertEquals("Idle_2", state.getCurrent(0).getAnimation().getName());
            assertAwakeSlotsIntact(skeleton, "hitTime=" + hitTime);
        }
    }

    @Test
    public void hitBeforeOpenRunsKeepsSleepAnimationUntilComingOutStarts() {
        Skeleton skeleton = new Skeleton(lagavulinData);
        AnimationState state = createLagavulinState();

        startAsleep(skeleton, state);
        AnimationState.TrackEntry sleepEntry = state.getCurrent(0);

        LagavulinWakeAnimationPatches.setHitAnimation(skeleton, state, 0, "Hit", false);
        LagavulinWakeAnimationPatches.addIdleAfterHitAnimation(state, 0, "Idle_2", true, 0.0f);

        assertSame("Idle_1 should stay active before ChangeStateAction(OPEN) runs", sleepEntry, state.getCurrent(0));
        assertNull("Idle_2 must not be queued onto Idle_1 before OPEN", sleepEntry.getNext());

        advance(skeleton, state, 0.1f);
        assertNotNull("Sleeping shell should not flash invisible before OPEN", skeleton.findSlot("Shell1").getAttachment());

        startOpening(state);
        advance(skeleton, state, 1.5f);
        assertEquals("Idle_2", state.getCurrent(0).getAnimation().getName());
        assertAwakeSlotsIntact(skeleton, "after delayed OPEN");
    }

    @Test
    public void hitAfterComingOutCompletesPlaysHitNormally() {
        Skeleton skeleton = new Skeleton(lagavulinData);
        AnimationState state = createLagavulinState();

        startAsleep(skeleton, state);
        startOpening(state);
        advance(skeleton, state, 1.5f);

        assertEquals("Idle_2", state.getCurrent(0).getAnimation().getName());
        assertFalse(LagavulinWakeAnimationPatches.isSleepingOrWaking(state.getCurrent(0)));

        AnimationState.TrackEntry hitEntry = LagavulinWakeAnimationPatches.setHitAnimation(
            skeleton,
            state,
            0,
            "Hit",
            false
        );
        AnimationState.TrackEntry idleEntry = LagavulinWakeAnimationPatches.addIdleAfterHitAnimation(
            state,
            0,
            "Idle_2",
            true,
            0.0f
        );

        assertEquals("Hit", hitEntry.getAnimation().getName());
        assertEquals("Idle_2", idleEntry.getAnimation().getName());
        assertSame(idleEntry, hitEntry.getNext());

        advance(skeleton, state, 1.0f);
        assertEquals("Idle_2", state.getCurrent(0).getAnimation().getName());
        assertAwakeSlotsIntact(skeleton, "after normal awake Hit");
    }

    @Test
    public void attackOrDebuffInterruptingComingOutRestoresAwakeSlotsWithoutReattachingSmoke() {
        String[] stateAnimations = { "Attack", "Debuff" };
        for (String animName : stateAnimations) {
            Skeleton skeleton = new Skeleton(lagavulinData);
            AnimationState state = createLagavulinState();

            startAsleep(skeleton, state);
            startOpening(state);
            advance(skeleton, state, 0.30f);

            // At t=0.30s, Coming_out has not yet attached Shell2 or EYE.
            assertNull(skeleton.findSlot("Shell2").getAttachment());
            assertNull(skeleton.findSlot("EYE").getAttachment());
            assertNull(skeleton.findSlot("smoke").getAttachment());

            LagavulinWakeAnimationPatches.setStateAnimation(skeleton, state, 0, animName, false);
            state.addAnimation(0, "Idle_2", true, 0.0f);

            advance(skeleton, state, 1.5f);
            assertEquals("Idle_2", state.getCurrent(0).getAnimation().getName());
            assertAwakeSlotsIntact(skeleton, "interrupted by " + animName);
            assertNull("smoke attachment must remain untouched", skeleton.findSlot("smoke").getAttachment());
            assertNull("smoke2 attachment must remain untouched", skeleton.findSlot("smoke2").getAttachment());
            assertNull("smoke3 attachment must remain untouched", skeleton.findSlot("smoke3").getAttachment());
        }
    }

    @Test
    public void externalInterruptionBeforeNextHitIsRepairedOnHit() {
        Skeleton skeleton = new Skeleton(lagavulinData);
        AnimationState state = createLagavulinState();

        startAsleep(skeleton, state);
        startOpening(state);
        advance(skeleton, state, 0.60f);

        // Simulate an external mod directly calling state.setAnimation(0, "Idle_2", true) mid-wake.
        state.setAnimation(0, "Idle_2", true);
        advance(skeleton, state, 0.2f);
        assertTrue("Shell2 should still be translucent before repair", skeleton.findSlot("Shell2").getColor().a < 0.5f);
        assertNull("EYE should still be missing before repair", skeleton.findSlot("EYE").getAttachment());

        LagavulinWakeAnimationPatches.setHitAnimation(skeleton, state, 0, "Hit", false);
        LagavulinWakeAnimationPatches.addIdleAfterHitAnimation(state, 0, "Idle_2", true, 0.0f);
        advance(skeleton, state, 1.0f);

        assertAwakeSlotsIntact(skeleton, "repaired after external interruption");
    }

    @Test
    public void nullArgumentsAreSafelyHandled() {
        assertNull(LagavulinWakeAnimationPatches.setHitAnimation(null, null, 0, "Hit", false));
        assertNull(LagavulinWakeAnimationPatches.addIdleAfterHitAnimation(null, 0, "Idle_2", true, 0.0f));
        assertNull(LagavulinWakeAnimationPatches.setStateAnimation(null, null, 0, "Attack", false));
        assertFalse(LagavulinWakeAnimationPatches.isSleepingOrWaking(null));
        LagavulinWakeAnimationPatches.restoreAwakeSlotsIfNeeded(null);
    }

    private static AnimationState createLagavulinState() {
        AnimationStateData stateData = new AnimationStateData(lagavulinData);
        stateData.setMix("Attack", "Idle_2", 0.25f);
        stateData.setMix("Hit", "Idle_2", 0.25f);
        stateData.setMix("Idle_1", "Idle_2", 0.5f);
        return new AnimationState(stateData);
    }

    private static void startAsleep(Skeleton skeleton, AnimationState state) {
        AnimationState.TrackEntry entry = state.setAnimation(0, "Idle_1", true);
        entry.setTime(1.0f);
        state.update(FRAME_DT);
        state.apply(skeleton);
    }

    private static void startOpening(AnimationState state) {
        LagavulinWakeAnimationPatches.setStateAnimation(null, state, 0, "Coming_out", false);
        state.addAnimation(0, "Idle_2", true, 0.0f);
    }

    private static void advance(Skeleton skeleton, AnimationState state, float seconds) {
        float elapsed = 0.0f;
        while (elapsed < seconds) {
            float step = Math.min(FRAME_DT, seconds - elapsed);
            state.update(step);
            state.apply(skeleton);
            elapsed += step;
        }
    }

    private static void assertAwakeSlotsIntact(Skeleton skeleton, String context) {
        Slot shell1 = skeleton.findSlot("Shell1");
        assertNull("Shell1 should be hidden (" + context + ")", shell1.getAttachment());

        Slot shell2 = skeleton.findSlot("Shell2");
        assertNotNull("Shell2 attachment missing (" + context + ")", shell2.getAttachment());
        assertEquals("Shell2", shell2.getAttachment().getName());
        assertEquals("Shell2 alpha (" + context + ")", 1.0f, shell2.getColor().a, 0.001f);

        Slot eye = skeleton.findSlot("EYE");
        assertNotNull("EYE attachment missing (" + context + ")", eye.getAttachment());
        assertEquals("EYE", eye.getAttachment().getName());
        assertEquals("EYE alpha (" + context + ")", 1.0f, eye.getColor().a, 0.001f);

        for (String legSlot : LEG_SLOTS) {
            Slot leg = skeleton.findSlot(legSlot);
            assertNotNull("Leg slot " + legSlot + " attachment missing (" + context + ")", leg.getAttachment());
            assertEquals("Leg slot " + legSlot + " alpha (" + context + ")", 1.0f, leg.getColor().a, 0.001f);
            assertEquals("Leg slot " + legSlot + " red (" + context + ")", 1.0f, leg.getColor().r, 0.001f);
        }
    }

    private static byte[] readResourceBytes(String resourcePath) throws IOException {
        InputStream in = LagavulinWakeAnimationPatchesTest.class.getClassLoader().getResourceAsStream(resourcePath);
        assertNotNull("Missing test resource: " + resourcePath, in);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static final class InMemoryFileHandle extends FileHandle {
        private final byte[] bytes;

        InMemoryFileHandle(String name, byte[] bytes) {
            super(name);
            this.bytes = bytes;
        }

        @Override
        public InputStream read() {
            return new ByteArrayInputStream(bytes);
        }
    }

    private static final class StubAttachmentLoader implements AttachmentLoader {
        private TextureRegion stubRegion() {
            return new TextureRegion() {
                @Override
                public int getRegionWidth() {
                    return 100;
                }

                @Override
                public int getRegionHeight() {
                    return 100;
                }
            };
        }

        @Override
        public RegionAttachment newRegionAttachment(Skin skin, String name, String path) {
            RegionAttachment attachment = new RegionAttachment(name);
            attachment.setRegion(stubRegion());
            return attachment;
        }

        @Override
        public MeshAttachment newMeshAttachment(Skin skin, String name, String path) {
            MeshAttachment attachment = new MeshAttachment(name);
            attachment.setRegion(stubRegion());
            return attachment;
        }

        @Override
        public BoundingBoxAttachment newBoundingBoxAttachment(Skin skin, String name) {
            return new BoundingBoxAttachment(name);
        }

        @Override
        public PathAttachment newPathAttachment(Skin skin, String name) {
            return new PathAttachment(name);
        }
    }
}
