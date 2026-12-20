package cn.autoforged.module_shop_redpacket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_redpacket.data.RedPacket;
import cn.autoforged.module_shop_redpacket.data.RedPacketSavedData;
import cn.autoforged.module_shop_redpacket.data.RedPacketSplitter;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class RedPacketCoreTest {
    @Test
    void evenSplitExactAndRemainder() {
        assertEquals(List.of(25L, 25L, 25L, 25L), RedPacketSplitter.even(100L, 4));
        assertEquals(List.of(4L, 4L, 3L), RedPacketSplitter.even(11L, 3));
        assertEquals(List.of(1L), RedPacketSplitter.even(1L, 1));
        assertThrows(IllegalArgumentException.class, () -> RedPacketSplitter.even(2L, 3));
        assertThrows(IllegalArgumentException.class, () -> RedPacketSplitter.even(10L, 0));
    }

    @Test
    void luckySplitPreservesTotalAndMinimum() {
        Random random = new Random(202603L);
        for (int trial = 0; trial < 100; trial++) {
            int count = 1 + random.nextInt(25);
            long total = count + random.nextInt(10_000);
            List<Long> shares = RedPacketSplitter.lucky(total, count, random);
            assertEquals(count, shares.size());
            long sum = 0L;
            for (long share : shares) {
                assertTrue(share >= 1L, "Every share must be >= 1");
                sum += share;
            }
            assertEquals(total, sum);
        }
    }

    @Test
    void redPacketAndSavedDataNbtRoundTrip() {
        UUID sender = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID claimerA = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        UUID claimerB = UUID.fromString("99999999-8888-7777-6666-555555555555");

        RedPacket packet = new RedPacket(
                "abc234", sender, "Alice", 100L, 3, true,
                "恭喜发财", "新年快乐", 1_000L, 61_000L,
                List.of(20L), "gold_coin", "金币");
        packet.claims.add(new RedPacket.Claim(claimerA, "Bob", 30L, 2_000L));
        packet.claims.add(new RedPacket.Claim(claimerB, "Carol", 50L, 3_000L));
        packet.refunded = 20L;
        packet.finished = true;
        packet.finishedAt = 4_000L;

        RedPacketSavedData saved = new RedPacketSavedData();
        saved.put(packet);
        CompoundTag serialized = saved.save(new CompoundTag(), null);

        RedPacketSavedData loaded = RedPacketSavedData.load(serialized, null);
        assertTrue(loaded.contains("abc234"));
        RedPacket restored = loaded.get("abc234");
        assertNotNull(restored);
        assertEquals(sender, restored.sender);
        assertEquals("Alice", restored.senderName);
        assertEquals(100L, restored.total);
        assertEquals(3, restored.count);
        assertTrue(restored.lucky);
        assertEquals("恭喜发财", restored.password);
        assertEquals("新年快乐", restored.greeting);
        assertEquals("gold_coin", restored.currencyTierKey);
        assertEquals("金币", restored.currencyName);
        assertEquals(List.of(20L), restored.pending);
        assertEquals(2, restored.claims.size());
        assertEquals(80L, restored.claimedTotal());
        assertEquals(claimerB, restored.best().player());
        assertEquals(50L, restored.best().amount());
        assertEquals(30L, restored.claimOf(claimerA).amount());
        assertEquals(20L, restored.refunded);
        assertTrue(restored.finished);
        assertEquals(4_000L, restored.finishedAt);

        loaded.prune(100_000L, 30_000L);
        assertFalse(loaded.contains("abc234"));
        assertNull(loaded.get("abc234"));
    }

    @Test
    void cleanStripsFormattingAndControlChars() {
        assertEquals("恭喜发财", RedPacketManager.clean("  §a§l恭喜发财\n\t ", 16));
        assertEquals("1234", RedPacketManager.clean("12345678", 4));
        assertEquals("", RedPacketManager.clean(null, 10));
    }
}
