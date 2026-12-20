package com.atoms.Bshop.blind.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** 客户端缓存：服务端为本玩家下发的快照（阶段、备战、匹配、本人视野下的对局、成交记录）。 */
public final class BlindAuctionState {
    public enum Phase { LOADOUT, QUEUE, MATCH, RESULT }

    /** 已知的一件藏品：lvl 1 轮廓 / 2 品质 / 3 全部信息。 */
    public record Item(int x, int y, int w, int h, int lvl, int tier, String name, String itemId, long value) {
        public boolean covers(int cx, int cy) {
            return cx >= x && cx < x + w && cy >= y && cy < y + h;
        }
    }

    public record SeatView(String name, boolean human, boolean me, boolean submitted, long[] bids) {}

    public record Log(int round, int type, String badge, String message) {}

    public record SeatResult(String name, boolean human, boolean winner, long[] bids, long dividend) {}

    public record Result(String zone, String currency, boolean practice, int theme, int comboSet, long comboBonus,
                         boolean flop, String winner, boolean human, long bid, long truth, long tax,
                         long profit, boolean instant, boolean defaulted, int rounds, String topItem, long topValue,
                         long at, List<SeatResult> seats) {
        static Result of(CompoundTag t) {
            List<SeatResult> seats = new ArrayList<>();
            ListTag l = t.getListOrEmpty("seats");
            for (int i = 0; i < l.size(); i++) {
                CompoundTag s = l.getCompoundOrEmpty(i);
                seats.add(new SeatResult(
                        s.getStringOr("n", ""),
                        s.getBooleanOr("h", false),
                        s.getBooleanOr("w", false),
                        s.getLongArray("bids").orElseGet(() -> new long[0]),
                        s.getLongOr("div", 0L)));
            }
            return new Result(
                    t.getStringOr("zone", ""),
                    t.getStringOr("currency", ""),
                    t.getBooleanOr("practice", false),
                    t.getIntOr("theme", 0),
                    t.getIntOr("comboSet", 0),
                    t.getLongOr("comboBonus", 0L),
                    t.getBooleanOr("flop", false),
                    t.getStringOr("winner", ""),
                    t.getBooleanOr("human", false),
                    t.getLongOr("bid", 0L),
                    t.getLongOr("truth", 0L),
                    t.getLongOr("tax", 0L),
                    t.getLongOr("profit", 0L),
                    t.getBooleanOr("instant", false),
                    t.getBooleanOr("defaulted", false),
                    t.getIntOr("rounds", 0),
                    t.getStringOr("topItem", ""),
                    t.getLongOr("topValue", 0L),
                    t.getLongOr("at", 0L),
                    seats);
        }
    }

    private static boolean received;
    private static Phase phase = Phase.LOADOUT;
    private static long balance;
    private static String currency = "星币";
    private static long unitScale = 1L;
    private static double tax = 0.05D;
    private static double dividend = 0.3D;

    private static int zone = 2;
    private static int role;
    private static boolean single;

    private static int queueCount;
    private static int queueSeats = 4;
    private static int queueWait;

    private static boolean matchPractice;
    private static long practiceCap = 120_000L;
    private static long myEscrowed;
    private static int vaultTheme;
    private static int comboSet;
    private static long comboBonus;
    private static int round = 1;
    private static int seconds;
    private static long floor;
    private static long myFloor;
    private static int itemCount;
    private static int cellCount;
    private static int matchRole;
    private static long myBid;
    private static boolean submitted;
    private static boolean toolThisRound;
    private static int toolsUsed;
    private static final List<Item> ITEMS = new ArrayList<>();
    private static final boolean[] EMPTY = new boolean[64];
    private static final List<SeatView> SEATS = new ArrayList<>();
    private static final List<Log> LOGS = new ArrayList<>();
    private static Result result;
    private static final List<Result> HISTORY = new ArrayList<>();

    // 纯客户端
    private static boolean keypadOpen;
    private static long keypad;
    /** 键盘里是预填的默认值：第一次按数字时先清空再输入。 */
    private static boolean keypadFresh;
    private static int armedTool = -1;
    private static String toast = "";
    private static long toastExpireAt;
    private static boolean historyOpen;

    private BlindAuctionState() {}

    public static void apply(CompoundTag t) {
        received = true;
        Phase next;
        try {
            next = Phase.valueOf(t.getStringOr("phase", "LOADOUT"));
        } catch (IllegalArgumentException e) {
            next = Phase.LOADOUT;
        }
        if (next != Phase.MATCH) {
            keypadOpen = false;
            armedTool = -1;
        }
        phase = next;
        balance = t.getLongOr("balance", 0L);
        String cur = t.getStringOr("currency", "");
        if (!cur.isEmpty()) currency = cur;
        unitScale = Math.max(1L, t.getLongOr("unitScale", 1L));
        tax = t.getDoubleOr("tax", 0.05D);
        dividend = t.getDoubleOr("dividend", 0.3D);

        CompoundTag lo = t.getCompoundOrEmpty("loadout");
        zone = lo.getIntOr("zone", 0);
        role = lo.getIntOr("role", 0);
        single = lo.getBooleanOr("single", false);

        HISTORY.clear();
        ListTag hist = t.getListOrEmpty("history");
        for (int i = 0; i < hist.size(); i++) HISTORY.add(Result.of(hist.getCompoundOrEmpty(i)));

        if (t.contains("queue")) {
            CompoundTag q = t.getCompoundOrEmpty("queue");
            zone = q.getIntOr("zone", zone);
            queueCount = q.getIntOr("count", 0);
            queueSeats = q.getIntOr("seats", 4);
            queueWait = q.getIntOr("wait", 0);
        }

        result = null;
        myEscrowed = 0L;
        if (t.contains("match")) {
            CompoundTag m = t.getCompoundOrEmpty("match");
            int nextRound = m.getIntOr("round", 1);
            if (nextRound != round) {
                keypadOpen = false;
                armedTool = -1;
            }
            zone = m.contains("zone") ? m.getIntOr("zone", zone) : zone;
            matchPractice = m.getBooleanOr("practice", false);
            practiceCap = Math.max(1L, m.getLongOr("practiceCap", 1L));
            myEscrowed = Math.max(0L, m.getLongOr("escrowed", 0L));
            vaultTheme = m.getIntOr("theme", 0);
            comboSet = m.getIntOr("comboSet", 0);
            comboBonus = m.getLongOr("comboBonus", 0L);
            round = nextRound;
            seconds = m.getIntOr("seconds", 0);
            floor = m.getLongOr("floor", 0L);
            myFloor = Math.max(floor, m.getLongOr("myFloor", 0L));
            itemCount = m.getIntOr("itemCount", 0);
            cellCount = m.getIntOr("cellCount", 0);
            matchRole = m.getIntOr("role", 0);
            myBid = m.getLongOr("myBid", 0L);
            submitted = m.getBooleanOr("submitted", false);
            toolThisRound = m.getBooleanOr("toolThisRound", false);
            toolsUsed = m.getIntOr("toolsUsed", 0);
            if (submitted || toolThisRound) armedTool = -1;
            ITEMS.clear();
            ListTag items = m.getListOrEmpty("items");
            for (int i = 0; i < items.size(); i++) {
                CompoundTag c = items.getCompoundOrEmpty(i);
                ITEMS.add(new Item(
                        c.getIntOr("x", 0),
                        c.getIntOr("y", 0),
                        c.getIntOr("w", 1),
                        c.getIntOr("h", 1),
                        c.getIntOr("lvl", 0),
                        c.contains("tier") ? c.getIntOr("tier", -1) : -1,
                        c.getStringOr("name", ""),
                        c.getStringOr("item", ""),
                        c.getLongOr("value", 0L)));
            }
            java.util.Arrays.fill(EMPTY, false);
            for (int c : m.getIntArray("empty").orElseGet(() -> new int[0])) {
                if (c >= 0 && c < EMPTY.length) EMPTY[c] = true;
            }
            SEATS.clear();
            ListTag seats = m.getListOrEmpty("seats");
            for (int i = 0; i < seats.size(); i++) {
                CompoundTag s = seats.getCompoundOrEmpty(i);
                SEATS.add(new SeatView(
                        s.getStringOr("n", ""),
                        s.getBooleanOr("h", false),
                        s.getBooleanOr("me", false),
                        s.getBooleanOr("s", false),
                        s.getLongArray("bids").orElseGet(() -> new long[0])));
            }
            LOGS.clear();
            ListTag logs = m.getListOrEmpty("logs");
            for (int i = 0; i < logs.size(); i++) {
                CompoundTag l = logs.getCompoundOrEmpty(i);
                LOGS.add(new Log(
                        l.getIntOr("r", 0),
                        l.getIntOr("t", 0),
                        l.getStringOr("b", ""),
                        l.getStringOr("m", "")));
            }
            if (m.contains("result")) result = Result.of(m.getCompoundOrEmpty("result"));
        }
    }

    public static void reset() {
        received = false;
        phase = Phase.LOADOUT;
        currency = "星币";
        unitScale = 1L;
        myEscrowed = 0L;
        keypadOpen = false;
        armedTool = -1;
        historyOpen = false;
        ITEMS.clear();
        SEATS.clear();
        LOGS.clear();
        HISTORY.clear();
        result = null;
    }

    public static void pushToast(String message) {
        toast = message;
        toastExpireAt = System.currentTimeMillis() + 4000L;
    }

    public static String activeToast() {
        return System.currentTimeMillis() > toastExpireAt ? "" : toast;
    }

    public static boolean received() { return received; }
    public static Phase phase() { return phase; }
    public static long balance() { return balance; }
    public static String currency() { return (currency == null || currency.isBlank()) ? "星币" : currency; }
    public static long unitScale() { return unitScale; }
    public static long myEscrowed() { return myEscrowed; }
    public static double tax() { return tax; }
    public static double dividend() { return dividend; }
    public static int zone() { return zone; }
    public static int role() { return role; }
    public static boolean single() { return single; }
    public static int queueCount() { return queueCount; }
    public static int queueSeats() { return queueSeats; }
    public static int queueWait() { return queueWait; }
    public static boolean matchPractice() { return matchPractice; }
    public static long practiceCap() { return practiceCap; }
    public static long effectiveBidCap() { return matchPractice ? practiceCap : (balance + myEscrowed); }
    public static int vaultTheme() { return vaultTheme; }
    public static int comboSet() { return comboSet; }
    public static long comboBonus() { return comboBonus; }
    public static int round() { return round; }
    public static int seconds() { return seconds; }
    public static long floor() { return floor; }
    /** 按本人视野（公开 + 角色 + 道具）推算的最低估值，只有自己知道。 */
    public static long myFloor() { return myFloor; }
    public static int itemCount() { return itemCount; }
    public static int cellCount() { return cellCount; }
    public static int matchRole() { return matchRole; }
    public static long myBid() { return myBid; }
    public static boolean submitted() { return submitted; }
    public static boolean toolThisRound() { return toolThisRound; }
    public static boolean toolUsed(int tool) { return (toolsUsed & (1 << tool)) != 0; }
    public static List<Item> items() { return ITEMS; }
    public static boolean knownEmpty(int cell) { return cell >= 0 && cell < EMPTY.length && EMPTY[cell]; }
    public static List<SeatView> seats() { return SEATS; }
    public static List<Log> logs() { return LOGS; }
    public static Result result() { return result; }
    public static List<Result> history() { return HISTORY; }

    public static boolean historyOpen() { return historyOpen; }
    public static void setHistoryOpen(boolean open) { historyOpen = open; }

    public static int armedTool() { return armedTool; }
    public static void setArmedTool(int tool) { armedTool = tool; }

    public static boolean isKeypadOpen() { return keypadOpen; }

    /** 打开报价键盘，默认填上一轮自己的报价（第 1 轮或上一轮报 0 时为 0）。 */
    public static void openKeypad() {
        long last = 0L;
        for (SeatView s : SEATS) {
            if (s.me() && s.bids().length > 0) last = s.bids()[s.bids().length - 1];
        }
        keypad = Math.max(0L, last);
        keypadFresh = keypad > 0;
        keypadOpen = true;
    }

    public static void setKeypadOpen(boolean open) { keypadOpen = open; }

    public static long keypadValue() { return keypad; }

    public static void setKeypadValue(long v) {
        keypadFresh = false;
        keypad = Math.max(0L, Math.min(9_999_999_999L, v));
    }

    /** 按数字键：数值左移后补位，天然没有前导 0。 */
    public static void appendDigits(String digits) {
        long v = keypadFresh ? 0L : keypad;
        keypadFresh = false;
        for (int i = 0; i < digits.length(); i++) {
            int d = digits.charAt(i) - '0';
            if (d < 0 || d > 9) continue;
            if (v > 999_999_999L) return;
            v = v * 10L + d;
        }
        setKeypadValue(v);
    }

    public static void backspace() {
        keypadFresh = false;
        keypad /= 10L;
    }
}
