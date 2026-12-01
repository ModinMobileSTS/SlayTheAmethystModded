package optispire.patches;

import basemod.abstracts.CustomCard;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.actions.common.DrawCardAction;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.cards.CardGroup;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import optispire.HandTextureResidency;
import optispire.RamSaver;
import optispire.RamSaverDiag;
import optispire.RamSaverFeatures;
import optispire.RunTextureResidency;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Own only resources reachable from this run's cards, never BaseMod's global image library. */
public final class PlayerCardTextureResidency {
    private static final long RESCAN_NANOS = 500_000_000L;
    private static final int NON_COMBAT_PREFETCH_PIPELINE = 6;
    private static final int DRAW_PREFETCH_LOOKAHEAD = 10;
    private static final long SMALL_UPLOAD_BUDGET_BYTES = 2L * 1024L * 1024L;
    private static final int SMALL_UPLOAD_MAX_COUNT = 8;
    private static final long SMALL_UPLOAD_BUDGET_NANOS = 2_000_000L;
    private static final boolean BASEMOD_AVAILABLE = baseModAvailable();
    private static final Map<Class<?>, List<Field>> TEXTURE_FIELDS = new HashMap<>();
    private static final LinkedHashMap<String, Long> candidates = new LinkedHashMap<>();
    private static final LinkedHashMap<String, Long> drawTextures = new LinkedHashMap<>();
    private static final LinkedHashMap<String, Long> upcomingTextures = new LinkedHashMap<>();
    private static final Set<AbstractCard> handSeen = Collections.newSetFromMap(new IdentityHashMap<AbstractCard, Boolean>());
    private static final Consumer<Texture> PROTECT_HAND_TEXTURE = HandTextureResidency::protect;
    private static DrawCardAction lastDrawAction;
    private static DrawCardAction waitingDraw;
    private static long drawWaitStarted;
    private static int drawWaitUpdates;
    private static AbstractPlayer owner;
    private static long nextScan;
    private static boolean dirty = true;
    private static boolean lastCombat;
    private static boolean coreRegistered;
    private static final LinkedHashMap<String, Long> coreTextures = new LinkedHashMap<>();

    private PlayerCardTextureResidency() { }

    @SpirePatch2(clz = CardCrawlGame.class, method = "update")
    public static class UpdatePatch {
        public static void Postfix() { update(); }
    }

    @SpirePatch2(clz = CardCrawlGame.class, method = "startOver")
    public static class EndRunPatch {
        public static void Prefix() { clear(); }
    }

    @SpirePatch2(clz = AbstractPlayer.class, method = "preBattlePrep")
    public static class BattleDeckPatch {
        public static void Postfix() {
            dirty = true;
            refresh();
            if (RamSaverFeatures.ASYNC_CARD_ART && owner != null) {
                prefetchDrawOrder(owner, DRAW_PREFETCH_LOOKAHEAD);
            }
        }
    }

    @SpirePatch2(clz = CardGroup.class, method = "addToTop")
    @SpirePatch2(clz = CardGroup.class, method = "addToBottom")
    @SpirePatch2(clz = CardGroup.class, method = "addToHand")
    @SpirePatch2(clz = CardGroup.class, method = "addToRandomSpot")
    @SpirePatch2(clz = CardGroup.class, method = "clear")
    @SpirePatch2(clz = CardGroup.class, method = "removeCard", paramtypez = {AbstractCard.class})
    public static class DeckChangedPatch {
        public static void Postfix(CardGroup __instance) {
            if (CardCrawlGame.mode != CardCrawlGame.GameMode.GAMEPLAY) return;
            AbstractPlayer player = AbstractDungeon.player;
            markDirty(__instance, player);
        }
    }

    static void markDirty(CardGroup group, AbstractPlayer player) {
        if (group != null && player != null && (group == player.masterDeck || group == player.hand
                || group == player.drawPile || group == player.discardPile
                || group == player.exhaustPile || group == player.limbo)) dirty = true;
    }

    /** Pause the action clock, not the render loop, while admitted missing cards are warmed. */
    @SpirePatch2(clz = DrawCardAction.class, method = "update")
    public static class BeforeDrawPatch {
        public static SpireReturn<Void> Prefix(DrawCardAction __instance) {
            boolean freshAction = lastDrawAction != __instance;
            if (freshAction) {
                lastDrawAction = __instance;
                dirty = true; // Also catch mods that directly appended to CardGroup.group.
            }
            refresh();
            if (RamSaverFeatures.ASYNC_CARD_ART) {
                if (freshAction) prefetchUpcomingDraw(__instance, owner);
                return SpireReturn.Continue();
            }
            return deferDraw(__instance, owner)
                    ? SpireReturn.Return(null) : SpireReturn.Continue();
        }
    }

    static void prefetchUpcomingDraw(DrawCardAction action, AbstractPlayer player) {
        if (action == null || owner == null || player != owner || action.isDone || action.amount <= 0
                || player.hasPower("No Draw") || player.hand == null || player.hand.size() >= 10) return;
        int lookahead = Math.min(action.amount + 5, DRAW_PREFETCH_LOOKAHEAD);
        prefetchDrawOrder(player, lookahead);
    }

    static void prefetchDrawOrder(AbstractPlayer player, int maxCards) {
        if (player == null || maxCards <= 0) return;
        int remaining = maxCards;
        if (player.drawPile != null && player.drawPile.group != null && !player.drawPile.group.isEmpty()) {
            AsyncCardPortraits.prefetchCardsFromTop(player.drawPile.group, remaining);
            remaining -= player.drawPile.group.size();
        }
        if (remaining > 0 && player.discardPile != null && player.discardPile.group != null) {
            AsyncCardPortraits.prefetchCards(player.discardPile.group, remaining);
        }
    }

    static boolean deferDraw(DrawCardAction action, AbstractPlayer player) {
        if (RamSaverFeatures.ASYNC_CARD_ART) return false;
        if (waitingDraw != action) {
            waitingDraw = action;
            drawWaitStarted = System.nanoTime();
            drawWaitUpdates = 0;
        }
        if (owner == null || player != owner || action.isDone || action.amount <= 0
                || player.hasPower("No Draw") || player.hand.size() >= 10) return false;
        // Backpressure or slow I/O must not hold the draw action indefinitely. Demand still loads safely.
        if (++drawWaitUpdates > 120 || System.nanoTime() - drawWaitStarted >= 500_000_000L) return false;
        if (!RunTextureResidency.hasPending(null)) return false;
        upcomingTextures.clear();
        upcomingTextures.putAll(coreTextures);
        Set<AbstractCard> seen = Collections.newSetFromMap(new IdentityHashMap<AbstractCard, Boolean>());
        int count = Math.min(action.amount, 10 - player.hand.size());
        // CardGroup's top is the final element. Do not warm an entire large deck just to draw one card.
        for (int i = player.drawPile.size() - 1; i >= 0 && count > 0; i--, count--) {
            collectCard(player.drawPile.group.get(i), upcomingTextures, seen, 0);
        }
        // Before a shuffle any discard can be drawn, but residency budget still bounds the work.
        if (count > 0) collectGroup(player.discardPile, upcomingTextures, seen);
        return deferDraw(upcomingTextures);
    }

    private static boolean deferDraw(Map<String, Long> textures) {
        if (!RunTextureResidency.hasPending(textures.keySet())) return false;
        if (FirstCombatPrewarmBudget.tryTextureStep()) RunTextureResidency.prewarmOne(textures.keySet());
        // Leave the upload frame free of newly started draw animation work, including the last step.
        return true;
    }

    private static void update() {
        RunTextureResidency.samplePressure();
        refresh();
        if (owner == null || Gdx.gl == null) return;
        AbstractRoom room = currentRoomIfReady();
        // Keep speculative uploads out of active card animations; decode itself is CPU-only.
        if (room == null || room.phase != AbstractRoom.RoomPhase.COMBAT) {
            if (RamSaverFeatures.ASYNC_CARD_ART) {
                pumpNonCombatAsyncPrewarm();
            } else if (RunTextureResidency.hasPending(null) && FirstCombatPrewarmBudget.tryTextureStep()) {
                RunTextureResidency.prewarmOne(null);
            }
        }
    }

    static void pumpNonCombatAsyncPrewarm() {
        if (!RunTextureResidency.hasPending(null)) return;
        RunTextureResidency.enqueueNonCombatDecodes(NON_COMBAT_PREFETCH_PIPELINE);
        if (!FirstCombatPrewarmBudget.canTextureStep()) return;
        int uploadedCount = 0;
        long uploadedBytes = 0L;
        long uploadStart = 0L;
        while (true) {
            String readyKey = RunTextureResidency.nextReadyKey();
            if (readyKey == null) break;
            long estBytes = optispire.TextureDecodeService.readyPixelBytes(readyKey);
            boolean small = estBytes > 0L && estBytes <= SMALL_UPLOAD_BUDGET_BYTES;
            if (!small) {
                if (uploadedCount > 0) break;
                if (!FirstCombatPrewarmBudget.tryTextureStep()) return;
                RunTextureResidency.uploadAdmittedKey(readyKey);
                RunTextureResidency.enqueueNonCombatDecodes(NON_COMBAT_PREFETCH_PIPELINE);
                return;
            }
            if (uploadedCount > 0 && (uploadedCount >= SMALL_UPLOAD_MAX_COUNT
                    || uploadedBytes + estBytes > SMALL_UPLOAD_BUDGET_BYTES)) {
                break;
            }
            if (uploadedCount == 0) {
                if (!FirstCombatPrewarmBudget.trySmallTextureStep()) return;
                uploadStart = System.nanoTime();
            }
            RunTextureResidency.uploadAdmittedKey(readyKey);
            uploadedCount++;
            uploadedBytes += estBytes;
            if (System.nanoTime() - uploadStart >= SMALL_UPLOAD_BUDGET_NANOS) {
                FirstCombatPrewarmBudget.escalateToFullCooldown();
                break;
            }
        }
        if (uploadedCount > 0) {
            RunTextureResidency.enqueueNonCombatDecodes(NON_COMBAT_PREFETCH_PIPELINE);
            return;
        }
        // Any remaining non-PNG non-portrait deck assets (e.g. custom JPEG backgrounds) keep ordinary cadence.
        String fallbackKey = RunTextureResidency.nextSyncFallbackKey();
        if (fallbackKey != null && FirstCombatPrewarmBudget.tryTextureStep()) {
            RunTextureResidency.uploadAdmittedKey(fallbackKey);
        }
    }

    private static void refresh() {
        // Do not initialize AbstractDungeon (and all its GL-backed screens) during splash/card edits.
        if (CardCrawlGame.mode != CardCrawlGame.GameMode.GAMEPLAY) {
            reconcile(null, false, false);
            return;
        }
        AbstractRoom room = currentRoomIfReady();
        reconcile(AbstractDungeon.player, room != null && room.phase == AbstractRoom.RoomPhase.COMBAT,
                AbstractDungeon.screen != AbstractDungeon.CurrentScreen.DEATH
                        && AbstractDungeon.screen != AbstractDungeon.CurrentScreen.VICTORY);
    }

    private static AbstractRoom currentRoomIfReady() {
        // GAMEPLAY is entered before the first map node is assigned. getCurrRoom() itself
        // dereferences that node, so checking its result for null is too late during startup.
        return AbstractDungeon.getCurrMapNode() == null ? null : AbstractDungeon.getCurrRoom();
    }

    static void reconcile(AbstractPlayer player, boolean combat, boolean active) {
        if (!active || player == null) {
            if (owner != null) clear();
            return;
        }
        long now = System.nanoTime();
        if (owner != player) {
            clear();
            owner = player;
        }
        // Hand ownership is independent of run admission, pressure, room phase and the slow rescan.
        // Observe direct group edits, late card fields and sampler changes on every game update.
        HandTextureResidency.beginUpdate();
        try {
            if (player.hand != null && player.hand.group != null && !player.hand.group.isEmpty()) {
                registerCoreTextures();
                for (String key : coreTextures.keySet()) HandTextureResidency.protect(key);
                collectGroup(player.hand, PROTECT_HAND_TEXTURE, handSeen);
            }
        } finally {
            handSeen.clear(); // Never retain cards or their preview graphs between updates.
            HandTextureResidency.endUpdate();
        }
        if (!RunTextureResidency.enabled()) return;
        dirty |= combat != lastCombat;
        if (!dirty && now < nextScan) return;
        dirty = false;
        lastCombat = combat;
        nextScan = now + RESCAN_NANOS;
        candidates.clear();
        registerCoreTextures();
        candidates.putAll(coreTextures);
        drawTextures.clear();
        drawTextures.putAll(coreTextures);
        Set<AbstractCard> seen = Collections.newSetFromMap(new IdentityHashMap<AbstractCard, Boolean>());
        if (combat) {
            collectGroup(player.drawPile, drawTextures, seen);
            // A draw may shuffle the discard pile before taking its next card.
            collectGroup(player.discardPile, drawTextures, seen);
            seen.clear();
            collectGroup(player.hand, candidates, seen);
            candidates.putAll(drawTextures);
        }
        collectGroup(player.masterDeck, candidates, seen);
        if (combat) {
            collectGroup(player.exhaustPile, candidates, seen);
            collectGroup(player.limbo, candidates, seen);
            collectCard(player.cardInUse, candidates, seen, 0);
        }
        RunTextureResidency.replaceCandidates(candidates);
    }

    private static void registerCoreTextures() {
        if (coreRegistered || Gdx.files == null) return;
        coreRegistered = true;
        for (String path : new String[] {"cardui/cardui.png", "cardui/cardui2.png",
                "cardui/cardui3.png", "cardui/cardui4.png", "orbs/orb.png"}) {
            try {
                String atlas = path.startsWith("orbs/") ? "orbs/orb.atlas" : "cardui/cardui.atlas";
                String key = PrewarmTextureRegistry.register(path, atlas);
                int[] size = RamSaver.getCachedTextureSize(key);
                if (key != null && size != null) coreTextures.put(key, estimate(key, size[0], size[1]));
            } catch (RuntimeException error) {
                RamSaverDiag.logRepeat("run_core_texture_failed", path, error.toString());
            }
        }
    }

    private static void collectGroup(CardGroup group, Map<String, Long> target, Set<AbstractCard> seen) {
        collectGroup(group, texture -> collectTexture(texture, target), seen);
    }

    private static void collectGroup(CardGroup group, Consumer<Texture> collector, Set<AbstractCard> seen) {
        if (group != null && group.group != null) {
            for (AbstractCard card : group.group) collectCard(card, collector, seen, 0);
        }
    }

    private static void collectCard(AbstractCard card, Map<String, Long> target, Set<AbstractCard> seen, int depth) {
        collectCard(card, texture -> collectTexture(texture, target), seen, depth);
    }

    private static void collectCard(AbstractCard card, Consumer<Texture> collector, Set<AbstractCard> seen, int depth) {
        if (card == null || !seen.add(card)) return;
        collectFields(card, collector);
        if (BASEMOD_AVAILABLE) BaseModSmallUi.collect(card, collector);
        // Mods can form preview cycles. The identity guard also deduplicates shared card instances.
        if (depth < 8) collectCard(card.cardsToPreview, collector, seen, depth + 1);
    }

    /** Instance Texture/TextureRegion fields only: no static caches and no arbitrary mod getters. */
    static void collectFields(Object card, Map<String, Long> target) {
        collectFields(card, texture -> collectTexture(texture, target));
    }

    private static void collectFields(Object card, Consumer<Texture> collector) {
        List<Field> fields = TEXTURE_FIELDS.get(card.getClass());
        if (fields == null) {
            fields = new ArrayList<>();
            for (Class<?> type = card.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (type.getName().equals("basemod.abstracts.CustomCard") && field.getName().contains("Large")) continue;
                    if (!Modifier.isStatic(field.getModifiers()) && (Texture.class.isAssignableFrom(field.getType())
                            || TextureRegion.class.isAssignableFrom(field.getType()))) {
                        field.setAccessible(true);
                        fields.add(field);
                    }
                }
            }
            TEXTURE_FIELDS.put(card.getClass(), fields);
        }
        for (Field field : fields) {
            try {
                Object value = field.get(card);
                Texture texture = value instanceof TextureRegion ? ((TextureRegion) value).getTexture()
                        : (Texture) value;
                if (RamSaverFeatures.ASYNC_CARD_ART && field.getDeclaringClass() == AbstractCard.class
                        && ("portrait".equals(field.getName()) || "jokePortrait".equals(field.getName())
                        || "portraitImg".equals(field.getName()))) RamSaver.markPortraitTexture(texture);
                collector.accept(texture);
            } catch (IllegalAccessException | RuntimeException error) {
                RamSaverDiag.logRepeat("run_card_field_failed", field.getName(), error.toString());
            }
        }
    }

    private static void collectTexture(Texture texture, Map<String, Long> target) {
        if (texture == null || texture.getRamSaverKey() == null) return;
        String key = texture.getRamSaverKey();
        if (target.containsKey(key)) return;
        // PNG/JPEG/header metadata only: collecting candidates must not materialize an image.
        target.put(key, texture.getRamSaverEstimatedBytes());
    }

    private static long estimate(String key, int width, int height) {
        long bytes = (long) width * height * 4L;
        RamSaver.FileTextureSupplier supplier = RamSaver.getTextureSupplier(key);
        // Cache keys include mipmap policy, so variants are charged independently.
        return supplier != null && supplier.usesMipMaps() ? bytes + bytes / 3L : bytes;
    }

    private static boolean baseModAvailable() {
        try {
            Class.forName("basemod.abstracts.CustomCard", false, PlayerCardTextureResidency.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }

    /** Keep the optional BaseMod class reference out of the vanilla card tracking path. */
    private static final class BaseModSmallUi {
        static void collect(AbstractCard card, Consumer<Texture> collector) {
            if (!(card instanceof CustomCard)) return;
            CustomCard custom = (CustomCard) card;
            // These are the small, combat-visible variants; never request the 500x380 portrait.
            try {
                collector.accept(custom.getBackgroundSmallTexture());
                collector.accept(custom.getOrbSmallTexture());
                collector.accept(custom.getBannerSmallTexture());
            } catch (RuntimeException error) {
                RamSaverDiag.logRepeat("run_card_ui_failed", card.cardID, error.toString());
            }
        }
    }

    private static void clear() {
        HandTextureResidency.clear();
        handSeen.clear();
        RunTextureResidency.clear();
        candidates.clear();
        drawTextures.clear();
        upcomingTextures.clear();
        lastDrawAction = null;
        waitingDraw = null;
        owner = null;
        nextScan = 0L;
        dirty = true;
        lastCombat = false;
    }
}
