package cn.autoforged.module_shop_quest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_quest.config.StockTradeNoteMatcher;
import org.junit.jupiter.api.Test;

class StockTradeNoteMatcherTest {

    @Test
    void matchesBothLongAndShortRealExecutions() {
        // 多头真实成交
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市买多 FARM ×20"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市平多 FARM ×20"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市限价平多成交 FARM ×10"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市买多差额退回 FARM"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市买多补扣 FARM"));

        // 空头真实成交（卖空 / 平空 / 限价平空 / 限价卖空成交调差）
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市卖空保证金 BREW ×20"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市平空结算 BREW ×20"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市限价平空结算 BREW ×10"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市卖空补足保证金 BREW"));
        assertTrue(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市卖空保证金差额退回 BREW"));
    }

    @Test
    void rejectsEscrowFreezeCancelRefundDividendAndLiquidation() {
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote(null));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote(""));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市限价买多冻结 FARM ×20"));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市限价卖空保证金 BREW ×20"));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市撤单退款 BREW"));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市分红"));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市下市清算 BREW"));
        assertFalse(StockTradeNoteMatcher.isVerifiedStockSpotTradeNote("股市空单强平退回保证金 BREW"));
    }
}
