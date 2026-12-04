package io.stamethyst.compatmod.render;

import com.esotericsoftware.spine.Animation;
import com.esotericsoftware.spine.AnimationState;
import com.esotericsoftware.spine.Skeleton;
import com.esotericsoftware.spine.Slot;
import com.esotericsoftware.spine.SlotData;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.cards.DamageInfo;
import com.megacrit.cardcrawl.monsters.exordium.Lagavulin;

import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;

/**
 * Prevents Lagavulin's awake shell/head ({@code Shell2}), eye ({@code EYE}), and leg slots from
 * being permanently lost or stuck semi-transparent when its {@code Coming_out} animation is
 * interrupted before reaching its end frame.
 */
public final class LagavulinWakeAnimationPatches {

    private static final String ANIM_IDLE_1 = "Idle_1";
    private static final String ANIM_COMING_OUT = "Coming_out";
    private static final String ANIM_IDLE_2 = "Idle_2";
    private static final String ANIM_HIT = "Hit";
    private static final String ANIM_ATTACK = "Attack";
    private static final String ANIM_DEBUFF = "Debuff";

    private static final String SLOT_SLEEP_SHELL = "Shell1";
    private static final String[] AWAKE_BODY_SLOTS = {
        "Shell2",
        "EYE",
        "1B", "1C", "1F",
        "2B", "2C", "2F",
        "3B", "3C", "3F",
        "4B", "4C", "4F"
    };

    private LagavulinWakeAnimationPatches() {}

    @SpirePatch2(
        clz = Lagavulin.class,
        method = "damage",
        paramtypez = { DamageInfo.class }
    )
    public static class LagavulinDamageAnimationPatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(MethodCall call) throws CannotCompileException {
                    if (!AnimationState.class.getName().equals(call.getClassName())) {
                        return;
                    }
                    String methodName = call.getMethodName();
                    if ("setAnimation".equals(methodName)) {
                        call.replace(
                            "{ $_ = io.stamethyst.compatmod.render.LagavulinWakeAnimationPatches"
                                + ".setHitAnimation(this.skeleton, $0, $1, $2, $3); }"
                        );
                    } else if ("addAnimation".equals(methodName)) {
                        call.replace(
                            "{ $_ = io.stamethyst.compatmod.render.LagavulinWakeAnimationPatches"
                                + ".addIdleAfterHitAnimation($0, $1, $2, $3, $4); }"
                        );
                    }
                }
            };
        }
    }

    @SpirePatch2(
        clz = Lagavulin.class,
        method = "changeState",
        paramtypez = { String.class }
    )
    public static class LagavulinChangeStateAnimationPatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(MethodCall call) throws CannotCompileException {
                    if (AnimationState.class.getName().equals(call.getClassName())
                        && "setAnimation".equals(call.getMethodName())) {
                        call.replace(
                            "{ $_ = io.stamethyst.compatmod.render.LagavulinWakeAnimationPatches"
                                + ".setStateAnimation(this.skeleton, $0, $1, $2, $3); }"
                        );
                    }
                }
            };
        }
    }

    public static AnimationState.TrackEntry setHitAnimation(
        Skeleton skeleton,
        AnimationState state,
        int trackIndex,
        String animationName,
        boolean loop
    ) {
        if (state == null) {
            return null;
        }
        if (trackIndex == 0 && ANIM_HIT.equals(animationName)) {
            AnimationState.TrackEntry current = state.getCurrent(0);
            if (isSleepingOrWaking(current)) {
                return current;
            }
            restoreAwakeSlotsIfNeeded(skeleton);
        }
        return state.setAnimation(trackIndex, animationName, loop);
    }

    public static AnimationState.TrackEntry addIdleAfterHitAnimation(
        AnimationState state,
        int trackIndex,
        String animationName,
        boolean loop,
        float delay
    ) {
        if (state == null) {
            return null;
        }
        if (trackIndex == 0 && ANIM_IDLE_2.equals(animationName)) {
            AnimationState.TrackEntry current = state.getCurrent(0);
            String currentName = animationNameOf(current);
            if (ANIM_IDLE_1.equals(currentName)) {
                return current;
            }
            if (ANIM_COMING_OUT.equals(currentName) && isIncompleteWakeEntry(current)) {
                AnimationState.TrackEntry next = current.getNext();
                if (next != null && ANIM_IDLE_2.equals(animationNameOf(next))) {
                    return next;
                }
            }
        }
        return state.addAnimation(trackIndex, animationName, loop, delay);
    }

    public static AnimationState.TrackEntry setStateAnimation(
        Skeleton skeleton,
        AnimationState state,
        int trackIndex,
        String animationName,
        boolean loop
    ) {
        if (state == null) {
            return null;
        }
        if (trackIndex == 0
            && (ANIM_ATTACK.equals(animationName) || ANIM_DEBUFF.equals(animationName))) {
            restoreAwakeSlotsIfNeeded(skeleton);
        }
        return state.setAnimation(trackIndex, animationName, loop);
    }

    public static boolean isSleepingOrWaking(AnimationState.TrackEntry current) {
        String name = animationNameOf(current);
        if (ANIM_IDLE_1.equals(name)) {
            return true;
        }
        return ANIM_COMING_OUT.equals(name) && isIncompleteWakeEntry(current);
    }

    public static void restoreAwakeSlotsIfNeeded(Skeleton skeleton) {
        if (skeleton == null) {
            return;
        }
        boolean repairedAny = false;
        for (int i = 0; i < AWAKE_BODY_SLOTS.length; i++) {
            Slot slot = skeleton.findSlot(AWAKE_BODY_SLOTS[i]);
            if (slot == null) {
                continue;
            }
            SlotData data = slot.getData();
            if (data == null) {
                continue;
            }
            boolean missingAttachment = data.getAttachmentName() != null && slot.getAttachment() == null;
            boolean alteredColor = !slot.getColor().equals(data.getColor());
            if (missingAttachment || alteredColor) {
                slot.setToSetupPose();
                repairedAny = true;
            }
        }
        if (repairedAny) {
            Slot sleepShell = skeleton.findSlot(SLOT_SLEEP_SHELL);
            if (sleepShell != null && sleepShell.getAttachment() != null) {
                sleepShell.setAttachment(null);
            }
        }
    }

    private static boolean isIncompleteWakeEntry(AnimationState.TrackEntry entry) {
        if (entry == null) {
            return false;
        }
        // Require the final frame to have actually been applied to the skeleton (lastTime >= endTime).
        return !entry.isComplete() || entry.getLastTime() < entry.getEndTime();
    }

    private static String animationNameOf(AnimationState.TrackEntry entry) {
        if (entry == null) {
            return null;
        }
        Animation animation = entry.getAnimation();
        return animation == null ? null : animation.getName();
    }
}
