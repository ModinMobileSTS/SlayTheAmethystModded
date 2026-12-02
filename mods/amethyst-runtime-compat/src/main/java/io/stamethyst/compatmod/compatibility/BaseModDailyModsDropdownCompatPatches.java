package io.stamethyst.compatmod.compatibility;

import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.Hitbox;
import com.megacrit.cardcrawl.helpers.input.InputHelper;

import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.FieldAccess;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps BaseMod's {@code basemod.DailyModsDropdown} open when a touch/left-click lands inside
 * the expanded dropdown panel or on one of its {@code DailyModIcon} entries.
 *
 * <p>Upstream {@code DailyModsDropdown.update()} closes {@code showModList} whenever
 * {@code !this.hitbox.hovered && InputHelper.justClickedLeft}, because {@code this.hitbox} only
 * covers the top-bar header button and desktop users hover over icons without clicking. On touch
 * devices under default settings, tapping a daily modifier icon sends a left click outside the
 * header hitbox, immediately collapsing the dropdown and hiding its {@code TipHelper} tooltip.
 */
public final class BaseModDailyModsDropdownCompatPatches {
    private static final String DAILY_MODS_DROPDOWN_CLASS = "basemod.DailyModsDropdown";
    private static final String ENABLED_PROP =
        "amethyst.runtime_compat.fix_basemod_daily_mods_dropdown_touch";
    private static final boolean ENABLED = readBooleanSystemProperty(ENABLED_PROP, true);
    private static final float BOX_TOP_OFFSET_UNSCALED = 60.0f;
    private static final float ICON_STEP_UNSCALED = 64.0f;
    private static final float DEFAULT_BOX_W_UNSCALED = 104.0f;
    private static final float DEFAULT_BOX_EDGE_H_UNSCALED = 32.0f;
    private static final float DEFAULT_BOX_BODY_H_UNSCALED = 64.0f;

    private static final Map<Class<?>, DropdownFieldAccess> DROPDOWN_FIELDS =
        new WeakHashMap<Class<?>, DropdownFieldAccess>();
    private static final Map<Class<?>, Field> ICON_HITBOX_FIELDS =
        new WeakHashMap<Class<?>, Field>();

    private BaseModDailyModsDropdownCompatPatches() {
    }

    @SpirePatch2(
        cls = DAILY_MODS_DROPDOWN_CLASS,
        method = "update",
        paramtypez = {},
        requiredModId = "basemod",
        optional = true
    )
    public static class DailyModsDropdownUpdatePatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(FieldAccess access) throws CannotCompileException {
                    if (!access.isWriter()) {
                        return;
                    }
                    if (!DAILY_MODS_DROPDOWN_CLASS.equals(access.getClassName())) {
                        return;
                    }
                    if (!"showModList".equals(access.getFieldName())) {
                        return;
                    }
                    access.replace(
                        "{ $proceed("
                            + BaseModDailyModsDropdownCompatPatches.class.getName()
                            + ".resolveShowModListOnOutsideClick($0, $1)); }"
                    );
                }
            };
        }
    }

    public static boolean resolveShowModListOnOutsideClick(
        Object dropdown,
        boolean requestedShowModList
    ) {
        return resolveShowModListOnOutsideClick(
            dropdown,
            requestedShowModList,
            InputHelper.mX,
            InputHelper.mY,
            Settings.scale,
            Settings.hideTopBar
        );
    }

    static boolean resolveShowModListOnOutsideClick(
        Object dropdown,
        boolean requestedShowModList,
        float pointerX,
        float pointerY,
        float uiScale,
        boolean hideTopBar
    ) {
        if (!ENABLED || requestedShowModList || dropdown == null || hideTopBar) {
            return requestedShowModList;
        }
        DropdownFieldAccess fields = getDropdownFields(dropdown.getClass());
        if (fields.showModList == null) {
            return requestedShowModList;
        }
        boolean currentlyShowing = readBooleanField(fields.showModList, dropdown, false);
        if (!currentlyShowing) {
            return false;
        }
        if (isPointerInsideExpandedDropdown(dropdown, fields, pointerX, pointerY, uiScale)) {
            InputHelper.justClickedLeft = false;
            return true;
        }
        return false;
    }

    static boolean isPointerInsideExpandedDropdown(
        Object dropdown,
        DropdownFieldAccess fields,
        float pointerX,
        float pointerY,
        float uiScale
    ) {
        List<?> icons = readListField(fields.dailyModIcons, dropdown);
        if (icons != null) {
            for (int i = 0; i < icons.size(); i++) {
                Object icon = icons.get(i);
                Hitbox hitbox = readIconHitbox(icon);
                if (isPointerInsideHitbox(hitbox, pointerX, pointerY)) {
                    return true;
                }
            }
        }

        List<?> dailyMods = readListField(fields.dailyMods, dropdown);
        int modCount = dailyMods != null ? dailyMods.size() : (icons != null ? icons.size() : 0);
        if (modCount <= 0 || fields.x == null || fields.y == null) {
            return false;
        }

        float scale = uiScale > 0.0f ? uiScale : 1.0f;
        float x = readFloatField(fields.x, dropdown, Float.NaN);
        float y = readFloatField(fields.y, dropdown, Float.NaN);
        if (Float.isNaN(x) || Float.isNaN(y)) {
            return false;
        }
        float boxW = readFloatField(fields.boxW, dropdown, DEFAULT_BOX_W_UNSCALED * scale);
        float boxEdgeH = readFloatField(fields.boxEdgeH, dropdown, DEFAULT_BOX_EDGE_H_UNSCALED * scale);
        float boxBodyH = readFloatField(fields.boxBodyH, dropdown, DEFAULT_BOX_BODY_H_UNSCALED * scale);

        // Mirrors DailyModsDropdown.render() -> renderBox(sb, this.y - 60f * Settings.scale).
        float boxTopY = y - BOX_TOP_OFFSET_UNSCALED * scale;
        float imagesHeight = Math.max(0, modCount - 1) * ICON_STEP_UNSCALED * scale;
        float left = x;
        float right = x + boxW;
        float top = boxTopY + boxEdgeH;
        float bottom = boxTopY - imagesHeight - boxBodyH;

        return pointerX >= left
            && pointerX <= right
            && pointerY >= bottom
            && pointerY <= top;
    }

    private static boolean isPointerInsideHitbox(Hitbox hitbox, float pointerX, float pointerY) {
        if (hitbox == null) {
            return false;
        }
        return pointerX >= hitbox.x
            && pointerX <= hitbox.x + hitbox.width
            && pointerY >= hitbox.y
            && pointerY <= hitbox.y + hitbox.height;
    }

    private static Hitbox readIconHitbox(Object icon) {
        if (icon == null) {
            return null;
        }
        Field field = getIconHitboxField(icon.getClass());
        if (field == null) {
            return null;
        }
        try {
            Object value = field.get(icon);
            return value instanceof Hitbox ? (Hitbox) value : null;
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    private static DropdownFieldAccess getDropdownFields(Class<?> clazz) {
        synchronized (DROPDOWN_FIELDS) {
            DropdownFieldAccess cached = DROPDOWN_FIELDS.get(clazz);
            if (cached != null) {
                return cached;
            }
            DropdownFieldAccess resolved = new DropdownFieldAccess(
                findField(clazz, "showModList"),
                findField(clazz, "dailyModIcons"),
                findField(clazz, "dailyMods"),
                findField(clazz, "x"),
                findField(clazz, "y"),
                findField(clazz, "BOX_W"),
                findField(clazz, "BOX_EDGE_H"),
                findField(clazz, "BOX_BODY_H")
            );
            DROPDOWN_FIELDS.put(clazz, resolved);
            return resolved;
        }
    }

    private static Field getIconHitboxField(Class<?> clazz) {
        synchronized (ICON_HITBOX_FIELDS) {
            if (ICON_HITBOX_FIELDS.containsKey(clazz)) {
                return ICON_HITBOX_FIELDS.get(clazz);
            }
            Field resolved = findField(clazz, "hitbox");
            ICON_HITBOX_FIELDS.put(clazz, resolved);
            return resolved;
        }
    }

    private static Field findField(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static boolean readBooleanField(Field field, Object owner, boolean fallback) {
        if (field == null || owner == null) {
            return fallback;
        }
        try {
            return field.getBoolean(owner);
        } catch (IllegalAccessException ignored) {
            return fallback;
        }
    }

    private static float readFloatField(Field field, Object owner, float fallback) {
        if (field == null || owner == null) {
            return fallback;
        }
        try {
            return field.getFloat(owner);
        } catch (IllegalAccessException ignored) {
            return fallback;
        }
    }

    private static List<?> readListField(Field field, Object owner) {
        if (field == null || owner == null) {
            return null;
        }
        try {
            Object value = field.get(owner);
            return value instanceof List ? (List<?>) value : null;
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    private static boolean readBooleanSystemProperty(String key, boolean defaultValue) {
        String configured = System.getProperty(key);
        if (configured == null) {
            return defaultValue;
        }
        configured = configured.trim();
        if (configured.length() == 0) {
            return defaultValue;
        }
        if ("false".equalsIgnoreCase(configured) || "0".equals(configured) || "off".equalsIgnoreCase(configured)) {
            return false;
        }
        if ("true".equalsIgnoreCase(configured) || "1".equals(configured) || "on".equalsIgnoreCase(configured)) {
            return true;
        }
        return defaultValue;
    }

    static final class DropdownFieldAccess {
        final Field showModList;
        final Field dailyModIcons;
        final Field dailyMods;
        final Field x;
        final Field y;
        final Field boxW;
        final Field boxEdgeH;
        final Field boxBodyH;

        DropdownFieldAccess(
            Field showModList,
            Field dailyModIcons,
            Field dailyMods,
            Field x,
            Field y,
            Field boxW,
            Field boxEdgeH,
            Field boxBodyH
        ) {
            this.showModList = showModList;
            this.dailyModIcons = dailyModIcons;
            this.dailyMods = dailyMods;
            this.x = x;
            this.y = y;
            this.boxW = boxW;
            this.boxEdgeH = boxEdgeH;
            this.boxBodyH = boxBodyH;
        }
    }
}
