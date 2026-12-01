package optispire.patches;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rewards.RewardItem;
import com.megacrit.cardcrawl.screens.CardRewardScreen;
import com.megacrit.cardcrawl.screens.CombatRewardScreen;
import com.megacrit.cardcrawl.screens.MasterDeckViewScreen;
import com.megacrit.cardcrawl.shop.ShopScreen;
import optispire.RamSaverFeatures;

import java.util.ArrayList;

/** Non-blocking speculative card portrait prefetch for reward, shop, and deck views. */
public final class CardPortraitPrefetch {
    private static final int REWARD_PREFETCH_LIMIT = 12;
    private static final int SHOP_PREFETCH_LIMIT = 10;
    private static final int DECK_VIEW_PREFETCH_LIMIT = 15;

    private CardPortraitPrefetch() { }

    @SpirePatch2(clz = CombatRewardScreen.class, method = "setupItemReward")
    public static class CombatRewards {
        public static void Postfix(CombatRewardScreen __instance) {
            if (!RamSaverFeatures.ASYNC_CARD_ART || __instance == null || __instance.rewards == null) return;
            try {
                int remaining = REWARD_PREFETCH_LIMIT;
                for (RewardItem item : __instance.rewards) {
                    if (remaining <= 0) break;
                    if (item == null || item.cards == null || item.cards.isEmpty()) continue;
                    AsyncCardPortraits.prefetchCards(item.cards, remaining);
                    remaining -= item.cards.size();
                }
            } catch (RuntimeException ignored) { }
        }
    }

    @SpirePatch2(clz = ShopScreen.class, method = "init", paramtypez = {ArrayList.class, ArrayList.class})
    public static class Shop {
        public static void Postfix(ShopScreen __instance) {
            if (!RamSaverFeatures.ASYNC_CARD_ART || __instance == null) return;
            try {
                int remaining = SHOP_PREFETCH_LIMIT;
                if (__instance.coloredCards != null && !__instance.coloredCards.isEmpty()) {
                    AsyncCardPortraits.prefetchCards(__instance.coloredCards, remaining);
                    remaining -= __instance.coloredCards.size();
                }
                if (remaining > 0 && __instance.colorlessCards != null && !__instance.colorlessCards.isEmpty()) {
                    AsyncCardPortraits.prefetchCards(__instance.colorlessCards, remaining);
                }
            } catch (RuntimeException ignored) { }
        }
    }

    @SpirePatch2(clz = CardRewardScreen.class, method = "open",
            paramtypez = {ArrayList.class, RewardItem.class, String.class})
    @SpirePatch2(clz = CardRewardScreen.class, method = "customCombatOpen",
            paramtypez = {ArrayList.class, String.class, boolean.class})
    @SpirePatch2(clz = CardRewardScreen.class, method = "chooseOneOpen",
            paramtypez = {ArrayList.class})
    public static class CardReward {
        public static void Postfix(CardRewardScreen __instance) {
            if (!RamSaverFeatures.ASYNC_CARD_ART || __instance == null || __instance.rewardGroup == null) return;
            try {
                AsyncCardPortraits.prefetchCards(__instance.rewardGroup, REWARD_PREFETCH_LIMIT);
            } catch (RuntimeException ignored) { }
        }
    }

    @SpirePatch2(clz = MasterDeckViewScreen.class, method = "open")
    public static class MasterDeckView {
        public static void Postfix() {
            if (!RamSaverFeatures.ASYNC_CARD_ART) return;
            try {
                if (AbstractDungeon.player != null && AbstractDungeon.player.masterDeck != null
                        && AbstractDungeon.player.masterDeck.group != null) {
                    AsyncCardPortraits.prefetchCards(AbstractDungeon.player.masterDeck.group, DECK_VIEW_PREFETCH_LIMIT);
                }
            } catch (RuntimeException ignored) { }
        }
    }
}
