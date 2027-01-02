package cn.autoforged.module_shop_quest.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 轻量 TOML 配置规格（Fabric 26.3 替代 NeoForge ModConfigSpec），
 * 保持与 {@code config/module_shop_quest-common.toml} 完全一致的分节、键名与注释。
 */
public final class QuestConfigSpec {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_quest/config");
    private static final String FILE_NAME = "module_shop_quest-common.toml";

    private final List<Entry<?>> entries;
    private final Map<String, Entry<?>> byPath = new LinkedHashMap<>();
    private final Path file;

    private QuestConfigSpec(List<Entry<?>> entries) {
        this.entries = entries;
        this.file = resolveConfigFile();
        for (Entry<?> entry : entries) {
            this.byPath.put(entry.fullPath, entry);
        }
        load();
    }

    private static Path resolveConfigFile() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        } catch (Throwable ignored) {
            return Path.of("config").resolve(FILE_NAME);
        }
    }

    private static boolean loaderReady() {
        try {
            return FabricLoader.getInstance() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public synchronized void save() {
        try {
            Path parent = this.file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            StringBuilder out = new StringBuilder();
            out.append("# Module-Shop Quest & Pass configuration (Fabric 26.3).\n");
            String currentSection = null;
            for (Entry<?> entry : this.entries) {
                if (entry.section == null ? currentSection != null : !entry.section.equals(currentSection)) {
                    if (out.length() > 0) {
                        out.append('\n');
                    }
                    currentSection = entry.section;
                    if (currentSection != null && !currentSection.isEmpty()) {
                        out.append('[').append(currentSection).append("]\n");
                    }
                }
                for (String line : entry.comment) {
                    for (String part : line.split("\\R")) {
                        out.append("# ").append(part).append('\n');
                    }
                }
                out.append(entry.name).append(" = ").append(entry.formatted()).append('\n');
            }
            Files.writeString(this.file, out.toString(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            LOG.warn("纪行配置写入失败：{}", error.toString());
        }
    }

    public synchronized void load() {
        try {
            if (!Files.isRegularFile(this.file)) {
                if (loaderReady()) {
                    save();
                }
                return;
            }
            List<String> lines = Files.readAllLines(this.file, StandardCharsets.UTF_8);
            String section = null;
            for (String rawLine : lines) {
                String line = stripComment(rawLine).trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.startsWith("[") && line.endsWith("]")) {
                    section = line.substring(1, line.length() - 1).trim();
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String raw = line.substring(eq + 1).trim();
                String fullPath = (section == null || section.isEmpty()) ? key : section + "." + key;
                Entry<?> entry = this.byPath.get(fullPath);
                if (entry != null) {
                    entry.read(raw);
                }
            }
        } catch (Throwable error) {
            LOG.warn("纪行配置读取失败，使用默认值：{}", error.toString());
        }
    }

    private static String stripComment(String line) {
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static Object parse(String raw) {
        String value = raw.trim();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
            return unescape(value.substring(1, value.length() - 1));
        }
        if (value.startsWith("'") && value.endsWith("'") && value.length() >= 2) {
            return value.substring(1, value.length() - 1);
        }
        if ("true".equalsIgnoreCase(value)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(value)) {
            return Boolean.FALSE;
        }
        try {
            if (value.indexOf('.') >= 0 || value.indexOf('e') >= 0 || value.indexOf('E') >= 0) {
                return Double.parseDouble(value);
            }
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return value;
        }
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                switch (c) {
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    default -> out.append(c);
                }
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String quote(String text) {
        if (text == null) {
            return "\"\"";
        }
        return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + '"';
    }

    public static final class Builder {
        private final List<Entry<?>> entries = new ArrayList<>();
        private final List<String> path = new ArrayList<>();
        private final List<String> pendingComments = new ArrayList<>();

        public Builder push(String section) {
            this.path.add(section);
            return this;
        }

        public Builder pop() {
            if (!this.path.isEmpty()) {
                this.path.remove(this.path.size() - 1);
            }
            return this;
        }

        public Builder comment(String comment) {
            this.pendingComments.add(comment == null ? "" : comment);
            return this;
        }

        private <T> Entry<T> entry(String name, Kind kind, T defaultValue, Predicate<Object> predicate) {
            Entry<T> entry = new Entry<>(String.join(".", this.path), name, kind, defaultValue,
                    this.pendingComments, predicate);
            this.entries.add(entry);
            this.pendingComments.clear();
            return entry;
        }

        public ConfigValue<String> define(String name, String defaultValue) {
            return new ConfigValue<>(entry(name, Kind.STRING, defaultValue, null));
        }

        public ConfigValue<String> define(String name, String defaultValue, Predicate<Object> validator) {
            return new ConfigValue<>(entry(name, Kind.STRING, defaultValue, validator));
        }

        public BooleanValue define(String name, boolean defaultValue) {
            return new BooleanValue(entry(name, Kind.BOOLEAN, defaultValue, null));
        }

        public IntValue defineInRange(String name, int defaultValue, int min, int max) {
            Entry<Integer> entry = entry(name, Kind.INT, defaultValue, null);
            entry.min = min;
            entry.max = max;
            return new IntValue(entry);
        }

        public LongValue defineInRange(String name, long defaultValue, long min, long max) {
            Entry<Long> entry = entry(name, Kind.LONG, defaultValue, null);
            entry.min = min;
            entry.max = max;
            return new LongValue(entry);
        }

        public DoubleValue defineInRange(String name, double defaultValue, double min, double max) {
            Entry<Double> entry = entry(name, Kind.DOUBLE, defaultValue, null);
            entry.doubleMin = min;
            entry.doubleMax = max;
            return new DoubleValue(entry);
        }

        public QuestConfigSpec build() {
            return new QuestConfigSpec(this.entries);
        }
    }

    private enum Kind {
        STRING, BOOLEAN, INT, LONG, DOUBLE
    }

    private static final class Entry<T> {
        final String section;
        final String name;
        final String fullPath;
        final Kind kind;
        final T defaultValue;
        final List<String> comment;
        final Predicate<Object> predicate;
        volatile T value;
        long min = Long.MIN_VALUE;
        long max = Long.MAX_VALUE;
        double doubleMin = -Double.MAX_VALUE;
        double doubleMax = Double.MAX_VALUE;

        Entry(String section, String name, Kind kind, T defaultValue, List<String> comment, Predicate<Object> predicate) {
            this.section = (section == null || section.isEmpty()) ? null : section;
            this.name = name;
            this.fullPath = this.section == null ? name : this.section + "." + name;
            this.kind = kind;
            this.defaultValue = defaultValue;
            this.value = defaultValue;
            this.comment = new ArrayList<>(comment);
            this.predicate = predicate;
        }

        @SuppressWarnings("unchecked")
        void read(String raw) {
            try {
                Object parsed = parse(raw);
                switch (this.kind) {
                    case STRING -> {
                        String text = String.valueOf(parsed);
                        if (this.predicate == null || this.predicate.test(text)) {
                            this.value = (T) text;
                        }
                    }
                    case BOOLEAN -> {
                        if (parsed instanceof Boolean bool) {
                            this.value = (T) bool;
                        } else if (parsed instanceof String text) {
                            this.value = (T) Boolean.valueOf(text);
                        }
                    }
                    case INT -> number(parsed).ifPresent(n -> {
                        long clamped = Math.max(this.min, Math.min(this.max, n.longValue()));
                        this.value = (T) Integer.valueOf((int) clamped);
                    });
                    case LONG -> number(parsed).ifPresent(n -> {
                        long clamped = Math.max(this.min, Math.min(this.max, n.longValue()));
                        this.value = (T) Long.valueOf(clamped);
                    });
                    case DOUBLE -> number(parsed).ifPresent(n -> {
                        double clamped = Math.max(this.doubleMin, Math.min(this.doubleMax, n.doubleValue()));
                        this.value = (T) Double.valueOf(clamped);
                    });
                }
            } catch (Throwable error) {
                LOG.warn("配置项 {} 解析失败（{}），保留默认值", this.fullPath, error.toString());
            }
        }

        private static Optional<Number> number(Object object) {
            if (object instanceof Number n) {
                return Optional.of(n);
            }
            if (object instanceof String s) {
                try {
                    return Optional.of(Double.parseDouble(s.trim()));
                } catch (NumberFormatException ignored) {
                }
            }
            return Optional.empty();
        }

        String formatted() {
            Object current = this.value;
            if (current instanceof String text) {
                return quote(text);
            }
            if (current instanceof Boolean bool) {
                return bool.toString();
            }
            if (current instanceof Number number) {
                if (current instanceof Double || current instanceof Float) {
                    return Double.toString(number.doubleValue());
                }
                return number.toString();
            }
            return "\"\"";
        }
    }

    public static class ConfigValue<T> {
        final Entry<T> entry;

        ConfigValue(Entry<T> entry) {
            this.entry = entry;
        }

        public T get() {
            return this.entry.value;
        }

        public void set(T value) {
            this.entry.value = value;
        }
    }

    public static final class BooleanValue extends ConfigValue<Boolean> {
        BooleanValue(Entry<Boolean> entry) {
            super(entry);
        }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        IntValue(Entry<Integer> entry) {
            super(entry);
        }
    }

    public static final class LongValue extends ConfigValue<Long> {
        LongValue(Entry<Long> entry) {
            super(entry);
        }
    }

    public static final class DoubleValue extends ConfigValue<Double> {
        DoubleValue(Entry<Double> entry) {
            super(entry);
        }
    }
}
