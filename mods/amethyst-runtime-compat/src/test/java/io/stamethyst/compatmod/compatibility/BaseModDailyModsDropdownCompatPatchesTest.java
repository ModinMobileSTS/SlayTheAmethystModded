package io.stamethyst.compatmod.compatibility;

import com.megacrit.cardcrawl.helpers.Hitbox;
import com.megacrit.cardcrawl.helpers.input.InputHelper;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BaseModDailyModsDropdownCompatPatchesTest {
    private static class FakeClickableUIElement {
        protected float x;
        protected float y;
        protected float hb_w;
        protected float hb_h;
        protected Hitbox hitbox;
    }

    private static final class FakeDailyModIcon extends FakeClickableUIElement {
        FakeDailyModIcon(float iconX, float iconY, float size) {
            this.x = iconX;
            this.y = iconY;
            this.hb_w = size;
            this.hb_h = size;
            this.hitbox = new Hitbox(iconX, iconY, size, size);
        }
    }

    private static final class FakeDailyModsDropdown extends FakeClickableUIElement {
        private final ArrayList<Object> dailyMods = new ArrayList<Object>();
        private final ArrayList<FakeDailyModIcon> dailyModIcons = new ArrayList<FakeDailyModIcon>();
        private boolean showModList;
        private final float BOX_EDGE_H;
        private final float BOX_BODY_H;
        private final float BOX_W;

        FakeDailyModsDropdown(float unscaledX, float unscaledYFromTop, int modCount, float scale, float screenHeight) {
            this.x = unscaledX * scale;
            this.y = screenHeight + unscaledYFromTop * scale;
            this.hb_w = 110.0f * scale;
            this.hb_h = 64.0f * scale;
            this.hitbox = new Hitbox(this.x, this.y, this.hb_w, this.hb_h);
            this.BOX_EDGE_H = 32.0f * scale;
            this.BOX_BODY_H = 64.0f * scale;
            this.BOX_W = 104.0f * scale;

            float textOffsetX = 22.0f * scale;
            float topOffsetY = 12.0f * scale;
            for (int i = 0; i < modCount; i++) {
                this.dailyMods.add(new Object());
                float rawY = this.y - topOffsetY - i * 64.0f * scale - 31.0f * scale;
                float iconY = rawY - 64.0f * scale;
                this.dailyModIcons.add(new FakeDailyModIcon(this.x + textOffsetX, iconY, 64.0f * scale));
            }
        }
    }

    @After
    public void resetInputState() {
        InputHelper.justClickedLeft = false;
    }

    @Test
    public void clickingDailyModIconWhileOpenKeepsDropdownOpenAndConsumesClick() {
        FakeDailyModsDropdown dropdown = new FakeDailyModsDropdown(1180.0f, -64.0f, 3, 1.0f, 1080.0f);
        dropdown.showModList = true;
        Hitbox secondIconHb = dropdown.dailyModIcons.get(1).hitbox;
        // Even if the icon hitbox has not been marked hovered yet on this frame, coordinate check catches it.
        secondIconHb.hovered = false;
        InputHelper.justClickedLeft = true;

        boolean nextShowModList = BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
            dropdown,
            false,
            secondIconHb.cX,
            secondIconHb.cY,
            1.0f,
            false
        );

        assertTrue(nextShowModList);
        assertFalse(InputHelper.justClickedLeft);
    }

    @Test
    public void clickingDropdownPaddingInsideRenderedBoxKeepsDropdownOpenAndConsumesClick() {
        FakeDailyModsDropdown dropdown = new FakeDailyModsDropdown(1180.0f, -64.0f, 3, 1.0f, 1080.0f);
        dropdown.showModList = true;
        InputHelper.justClickedLeft = true;

        // Inside the left margin of the rendered box (x..x+22), outside the 64px icon hitbox.
        float paddingX = dropdown.x + 8.0f;
        float paddingY = dropdown.dailyModIcons.get(0).hitbox.cY;

        boolean nextShowModList = BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
            dropdown,
            false,
            paddingX,
            paddingY,
            1.0f,
            false
        );

        assertTrue(nextShowModList);
        assertFalse(InputHelper.justClickedLeft);
    }

    @Test
    public void clickingOutsideDropdownClosesItWithoutConsumingClick() {
        FakeDailyModsDropdown dropdown = new FakeDailyModsDropdown(1180.0f, -64.0f, 3, 1.0f, 1080.0f);
        dropdown.showModList = true;
        InputHelper.justClickedLeft = true;

        boolean nextShowModList = BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
            dropdown,
            false,
            400.0f,
            500.0f,
            1.0f,
            false
        );

        assertFalse(nextShowModList);
        assertTrue(InputHelper.justClickedLeft);
    }

    @Test
    public void clickingWhereDropdownWouldBeWhileClosedDoesNotOpenOrConsumeClick() {
        FakeDailyModsDropdown dropdown = new FakeDailyModsDropdown(1180.0f, -64.0f, 3, 1.0f, 1080.0f);
        dropdown.showModList = false;
        Hitbox firstIconHb = dropdown.dailyModIcons.get(0).hitbox;
        InputHelper.justClickedLeft = true;

        boolean nextShowModList = BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
            dropdown,
            false,
            firstIconHb.cX,
            firstIconHb.cY,
            1.0f,
            false
        );

        assertFalse(nextShowModList);
        assertTrue(InputHelper.justClickedLeft);
    }

    @Test
    public void clickingWhileTopBarHiddenClosesDropdownWithoutConsumingClick() {
        FakeDailyModsDropdown dropdown = new FakeDailyModsDropdown(1180.0f, -64.0f, 3, 1.0f, 1080.0f);
        dropdown.showModList = true;
        Hitbox firstIconHb = dropdown.dailyModIcons.get(0).hitbox;
        InputHelper.justClickedLeft = true;

        boolean nextShowModList = BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
            dropdown,
            false,
            firstIconHb.cX,
            firstIconHb.cY,
            1.0f,
            true
        );

        assertFalse(nextShowModList);
        assertTrue(InputHelper.justClickedLeft);
    }

    @Test
    public void scaledSingleAndMultiModDropdownBoundsMatchRenderedGeometry() {
        float scale = 1.25f;
        FakeDailyModsDropdown singleMod = new FakeDailyModsDropdown(1180.0f, -64.0f, 1, scale, 1440.0f);
        singleMod.showModList = true;
        Hitbox singleIcon = singleMod.dailyModIcons.get(0).hitbox;
        InputHelper.justClickedLeft = true;

        assertTrue(
            BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
                singleMod,
                false,
                singleIcon.cX,
                singleIcon.cY,
                scale,
                false
            )
        );
        assertFalse(InputHelper.justClickedLeft);

        // Just below the bottom edge of the single-mod box should close it.
        InputHelper.justClickedLeft = true;
        float belowSingleBottom = singleMod.y - 60.0f * scale - 64.0f * scale - 5.0f;
        assertFalse(
            BaseModDailyModsDropdownCompatPatches.resolveShowModListOnOutsideClick(
                singleMod,
                false,
                singleIcon.cX,
                belowSingleBottom,
                scale,
                false
            )
        );
        assertTrue(InputHelper.justClickedLeft);
    }
}
