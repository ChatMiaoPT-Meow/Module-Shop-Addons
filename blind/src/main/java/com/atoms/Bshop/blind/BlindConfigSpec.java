package com.atoms.Bshop.blind;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 轻量 TOML 配置规格（Fabric 26.3，替代 NeoForge ModConfigSpec）。 */
public final class BlindConfigSpec {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_blind/config");

    private final List<Entry<?>> entries;
    private final Map<String, Entry<?>> byPath = new LinkedHashMap<>();
    private final Path file;

    private BlindConfigSpec(String fileName, List<Entry<?>> entries) {
        this.entries = entries;
        this.file = resolveConfigDir().resolve(fileName);
        for (Entry<?> entry : entries) {
            this.byPath.put(entry.fullPath, entry);
        }
        load();
    }

    private static boolean isLoaderAvailable() {
        try {
            return FabricLoader.getInstance() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Path resolveConfigDir() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader != null) {
                return loader.getConfigDir();
            }
        } catch (Throwable ignored) {
        }
        return Path.of("config");
    }

    public synchronized void save() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            StringBuilder out = new StringBuilder();
            out.append("# Module-Shop Blind Vault configuration (Fabric 26.3).\n");
            String currentSection = null;
            for (Entry<?> entry : entries) {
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
            Files.writeString(file, out.toString(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            LOG.warn("盲仓配置写入失败：{}", error.toString());
        }
    }

    public synchronized void load() {
        try {
            if (!Files.isRegularFile(file)) {
                if (isLoaderAvailable()) {
                    save();
                }
                return;
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            String section = null;
            for (String rawLine : lines) {
                String line = stripComment(rawLine).trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("[") && line.endsWith("]")) {
                    section = line.substring(1, line.length() - 1).trim();
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                String raw = line.substring(eq + 1).trim();
                String fullPath = section == null || section.isEmpty() ? key : section + "." + key;
                Entry<?> entry = byPath.get(fullPath);
                if (entry != null) {
                    entry.read(raw);
                }
            }
        } catch (Throwable error) {
            LOG.warn("盲仓配置读取失败，保留默认值：{}", error.toString());
        }
    }

    private static String stripComment(String line) {
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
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
            return value.substring(1, value.length() - 1);
        }
        if ("true".equalsIgnoreCase(value)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(value)) return Boolean.FALSE;
        try {
            if (value.indexOf('.') >= 0 || value.indexOf('e') >= 0 || value.indexOf('E') >= 0) {
                return Double.parseDouble(value);
            }
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return value;
        }
    }

    public static final class Builder {
        private final List<Entry<?>> entries = new ArrayList<>();
        private final List<String> path = new ArrayList<>();
        private final List<String> pendingComments = new ArrayList<>();

        public Builder push(String section) {
            path.add(section);
            return this;
        }

        public Builder pop() {
            if (!path.isEmpty()) path.remove(path.size() - 1);
            return this;
        }

        public Builder comment(String... comments) {
            if (comments != null) {
                for (String c : comments) pendingComments.add(c == null ? "" : c);
            }
            return this;
        }

        private <T> Entry<T> entry(String name, Kind kind, T defaultValue) {
            Entry<T> entry = new Entry<>(String.join(".", path), name, kind, defaultValue, pendingComments);
            entries.add(entry);
            pendingComments.clear();
            return entry;
        }

        public BooleanValue define(String name, boolean defaultValue) {
            return new BooleanValue(entry(name, Kind.BOOLEAN, defaultValue));
        }

        public IntValue defineInRange(String name, int defaultValue, int min, int max) {
            Entry<Integer> e = entry(name, Kind.INT, defaultValue);
            e.min = min;
            e.max = max;
            return new IntValue(e);
        }

        public LongValue defineInRange(String name, long defaultValue, long min, long max) {
            Entry<Long> e = entry(name, Kind.LONG, defaultValue);
            e.min = min;
            e.max = max;
            return new LongValue(e);
        }

        public DoubleValue defineInRange(String name, double defaultValue, double min, double max) {
            Entry<Double> e = entry(name, Kind.DOUBLE, defaultValue);
            e.doubleMin = min;
            e.doubleMax = max;
            return new DoubleValue(e);
        }

        public BlindConfigSpec build(String fileName) {
            return new BlindConfigSpec(fileName, entries);
        }
    }

    private enum Kind { BOOLEAN, INT, LONG, DOUBLE }

    private static final class Entry<T> {
        final String section;
        final String name;
        final String fullPath;
        final Kind kind;
        final T defaultValue;
        final List<String> comment;
        T value;
        long min = Long.MIN_VALUE;
        long max = Long.MAX_VALUE;
        double doubleMin = -Double.MAX_VALUE;
        double doubleMax = Double.MAX_VALUE;

        Entry(String section, String name, Kind kind, T defaultValue, List<String> comment) {
            this.section = section == null || section.isEmpty() ? null : section;
            this.name = name;
            this.fullPath = this.section == null ? name : this.section + "." + name;
            this.kind = kind;
            this.defaultValue = defaultValue;
            this.value = defaultValue;
            this.comment = new ArrayList<>(comment);
        }

        @SuppressWarnings("unchecked")
        void read(String raw) {
            try {
                Object parsed = parse(raw);
                switch (kind) {
                    case BOOLEAN -> {
                        if (parsed instanceof Boolean b) value = (T) b;
                        else if (parsed instanceof String s) value = (T) Boolean.valueOf(s);
                    }
                    case INT -> number(parsed).ifPresent(n ->
                            value = (T) Integer.valueOf((int) Math.max(min, Math.min(max, n.longValue()))));
                    case LONG -> number(parsed).ifPresent(n ->
                            value = (T) Long.valueOf(Math.max(min, Math.min(max, n.longValue()))));
                    case DOUBLE -> number(parsed).ifPresent(n ->
                            value = (T) Double.valueOf(Math.max(doubleMin, Math.min(doubleMax, n.doubleValue()))));
                }
            } catch (Throwable error) {
                LOG.warn("盲仓配置项 {} 解析失败，保留默认值", fullPath);
            }
        }

        private static Optional<Number> number(Object obj) {
            if (obj instanceof Number n) return Optional.of(n);
            if (obj instanceof String s) {
                try { return Optional.of(Double.parseDouble(s.trim())); } catch (NumberFormatException ignored) {}
            }
            return Optional.empty();
        }

        String formatted() {
            return String.valueOf(value);
        }
    }

    public static class ConfigValue<T> {
        final Entry<T> entry;
        ConfigValue(Entry<T> entry) { this.entry = entry; }
        public T get() { return entry.value; }
        public void set(T value) { entry.value = value; }
        public T getDefault() { return entry.defaultValue; }
    }

    public static final class BooleanValue extends ConfigValue<Boolean> {
        BooleanValue(Entry<Boolean> entry) { super(entry); }
    }

    public static final class IntValue extends ConfigValue<Integer> {
        IntValue(Entry<Integer> entry) { super(entry); }
    }

    public static final class LongValue extends ConfigValue<Long> {
        LongValue(Entry<Long> entry) { super(entry); }
    }

    public static final class DoubleValue extends ConfigValue<Double> {
        DoubleValue(Entry<Double> entry) { super(entry); }
    }
}
