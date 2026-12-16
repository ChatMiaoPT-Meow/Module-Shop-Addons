package cn.autoforged.module_shop_mobdrop.server;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * 纯 Java 掉落规则匹配与金额随机引擎（零 Minecraft 运行时依赖，便于单元测试）。
 *
 * <p>匹配优先级：
 * <ol>
 *     <li>{@link MatcherKind#EXACT}（精确实体 ID，如 {@code minecraft:zombie}）：权重 4</li>
 *     <li>{@link MatcherKind#TAG}（实体标签，如 {@code #c:bosses}）：权重 3</li>
 *     <li>{@link MatcherKind#NAMESPACE}（整模组通配，如 {@code cataclysm:*}）：权重 2</li>
 *     <li>{@link MatcherKind#CATEGORY}（内置分类兜底，{@code @boss} > {@code @monster}/{@code @animal} > {@code @all}）：权重 1</li>
 * </ol>
 * 同层级内按 {@code rule.priority} 降序，再按列表顺序取首条。
 */
public final class DropRuleMatcher {
    public enum MatcherKind {
        EXACT(4),
        TAG(3),
        NAMESPACE(2),
        CATEGORY(1);

        public final int tier;

        MatcherKind(int tier) {
            this.tier = tier;
        }
    }

    public enum EntityClass {
        MONSTER,
        ANIMAL,
        OTHER
    }

    private DropRuleMatcher() {
    }

    public static MatcherKind classifyTarget(String target) {
        String t = normalize(target);
        if (t.startsWith("#")) {
            return MatcherKind.TAG;
        }
        if (t.startsWith("@")) {
            return MatcherKind.CATEGORY;
        }
        if (t.endsWith(":*")) {
            return MatcherKind.NAMESPACE;
        }
        return MatcherKind.EXACT;
    }

    /**
     * 为一次击杀匹配优先级最高的启用规则；无匹配返回 {@code null}。
     */
    public static MobDropRule match(String entityId, Set<String> entityTags, boolean isBoss,
                                    EntityClass entityClass, List<MobDropRule> rules) {
        if (entityId == null || entityId.isBlank() || rules == null || rules.isEmpty()) {
            return null;
        }
        String normId = normalize(entityId);
        int colon = normId.indexOf(':');
        String namespace = colon > 0 ? normId.substring(0, colon) : "";
        Set<String> tags = entityTags == null ? Set.of() : entityTags;

        MobDropRule best = null;
        int bestTier = -1;
        int bestSubTier = -1;
        int bestPriority = Integer.MIN_VALUE;

        for (MobDropRule rule : rules) {
            if (rule == null || !rule.enabled || rule.target == null || rule.target.isBlank()) {
                continue;
            }
            String target = normalize(rule.target);
            MatcherKind kind = classifyTarget(target);
            int subTier = 0;
            boolean matched;
            switch (kind) {
                case EXACT -> matched = target.equals(normId);
                case TAG -> {
                    String tagName = target.substring(1);
                    matched = containsIgnoreCase(tags, tagName);
                }
                case NAMESPACE -> {
                    String prefix = target.substring(0, target.length() - 2);
                    matched = !namespace.isEmpty() && namespace.equals(prefix);
                }
                case CATEGORY -> {
                    switch (target) {
                        case "@boss" -> {
                            matched = isBoss;
                            subTier = 3;
                        }
                        case "@monster" -> {
                            matched = entityClass == EntityClass.MONSTER;
                            subTier = 2;
                        }
                        case "@animal" -> {
                            matched = entityClass == EntityClass.ANIMAL;
                            subTier = 2;
                        }
                        case "@all" -> {
                            matched = true;
                            subTier = 1;
                        }
                        default -> matched = false;
                    }
                }
                default -> matched = false;
            }
            if (!matched) {
                continue;
            }
            boolean better = kind.tier > bestTier
                    || (kind.tier == bestTier && subTier > bestSubTier)
                    || (kind.tier == bestTier && subTier == bestSubTier && rule.priority > bestPriority);
            if (better) {
                best = rule;
                bestTier = kind.tier;
                bestSubTier = subTier;
                bestPriority = rule.priority;
            }
        }
        return best;
    }

    /**
     * 按规则随机计算本次掉落金额（含触发概率、区间随机、抢夺加成与防刷衰减系数）。
     * 未触发概率或折算后 <= 0 时返回 0。
     */
    public static long rollReward(MobDropRule rule, int lootingLevel, double globalLootingBonus,
                                  double rateMultiplier, long maxSingleDrop, RandomGenerator rng) {
        if (rule == null || !rule.enabled || rateMultiplier <= 0.0D) {
            return 0L;
        }
        double chance = Math.max(0.0D, Math.min(1.0D, rule.chance));
        if (chance <= 0.0D) {
            return 0L;
        }
        if (chance < 1.0D && rng.nextDouble() >= chance) {
            return 0L;
        }
        long min = Math.max(0L, Math.min(rule.minAmount, rule.maxAmount));
        long max = Math.max(min, Math.max(rule.minAmount, rule.maxAmount));
        if (max <= 0L) {
            return 0L;
        }
        long base;
        if (min == max) {
            base = min;
        } else {
            long span = max - min;
            if (span == Long.MAX_VALUE) {
                base = min + Math.abs(rng.nextLong());
            } else {
                base = min + rng.nextLong(span + 1L);
            }
        }
        if (base <= 0L) {
            return 0L;
        }
        double bonusPerLevel = rule.lootingBonus >= 0.0D ? rule.lootingBonus : Math.max(0.0D, globalLootingBonus);
        int safeLooting = Math.max(0, lootingLevel);
        double lootingMul = 1.0D + bonusPerLevel * safeLooting;
        double scaled = base * lootingMul * rateMultiplier;
        long result = Math.round(scaled);
        if (result <= 0L && rateMultiplier > 0.0D) {
            result = 1L;
        }
        long cap = maxSingleDrop > 0L ? maxSingleDrop : Long.MAX_VALUE;
        return Math.min(cap, Math.max(0L, result));
    }

    private static boolean containsIgnoreCase(Set<String> set, String target) {
        if (set.contains(target)) {
            return true;
        }
        for (String item : set) {
            if (item != null && item.equalsIgnoreCase(target)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
