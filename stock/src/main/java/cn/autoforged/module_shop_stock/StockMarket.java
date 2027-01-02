package cn.autoforged.module_shop_stock;

import cn.autoforged.module_shop_stock.market.RealFeedPresets;
import cn.autoforged.module_shop_stock.market.StockDef;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * v3.0 默认即装即用的 26 只全球实盘标的（8 加密 + 8 美股 + 6 A股 + 4 港股），
 * 全部按 1:1 真实价格接入，支持小数 K 线与碎股交易。
 */
public final class StockMarket {
    public static final List<StockDef> SEED = RealFeedPresets.toSeedDefs();

    /** v2.x 遗留虚拟股代码清单（仅用于旧档识别与按需清理，新档不再默认创建）。 */
    public static final Set<String> LEGACY_SIMULATED_SYMBOLS = Set.of(
            "FARM", "BREW", "PAST",
            "MINE", "NETR", "CRYS",
            "RED", "PIST", "COPP",
            "VOID", "PORT", "NAUT",
            "BLAZ", "LAVA", "SOLR",
            "RAIL", "OBSD", "BRCK",
            "ALCH", "ENCH", "SOUL",
            "EMRD", "GOLD", "GILD"
    );

    private StockMarket() {
    }

    public static boolean isValidSymbol(String symbol) {
        if (symbol == null) {
            return false;
        }
        int length = symbol.length();
        if (length < 2 || length > 8) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            char c = symbol.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    public static String normalizeSymbol(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }
}
