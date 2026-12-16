package cn.autoforged.module_shop_quest.config;

/**
 * 股市真实成交流水备注匹配器（纯 Java，便于 1.21.1 / 1.20.1 共用与单元测试）。
 *
 * <p>同时识别多头与空头的真实成交（市价买多/平多/卖空/平空、限价平多/平空成交、限价开多/开空成交调差）；
 * 严格排除可零成本撤单退款的限价挂单冻结（{@code 股市限价买多冻结 } / {@code 股市限价卖空保证金 }）、
 * 撤单退款、分红与被动强平退还，防止刷任务。
 */
public final class StockTradeNoteMatcher {
    private StockTradeNoteMatcher() {
    }

    public static boolean isVerifiedStockSpotTradeNote(String note) {
        if (note == null || note.isEmpty()) {
            return false;
        }
        return note.startsWith("股市买多 ")
                || note.startsWith("股市平多 ")
                || note.startsWith("股市限价平多成交 ")
                || note.startsWith("股市买多差额退回 ")
                || note.startsWith("股市买多补扣 ")
                || note.startsWith("股市卖空保证金 ")
                || note.startsWith("股市平空结算 ")
                || note.startsWith("股市限价平空结算 ")
                || note.startsWith("股市卖空补足保证金 ")
                || note.startsWith("股市卖空保证金差额退回 ");
    }
}
