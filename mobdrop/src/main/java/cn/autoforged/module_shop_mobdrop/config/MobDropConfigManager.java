package cn.autoforged.module_shop_mobdrop.config;

import cn.autoforged.module_shop_mobdrop.MobDropMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.fabricmc.loader.api.FabricLoader;

/**
 * {@code config/module_shop_mobdrop.json} 读写与热重载管理器。
 */
public final class MobDropConfigManager {
    public static final String FILE_NAME = "module_shop_mobdrop.json";
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static volatile MobDropConfigData current = MobDropConfigData.createDefault();

    private MobDropConfigManager() {
    }

    public static MobDropConfigData get() {
        return current;
    }

    public static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    public static String toJson(MobDropConfigData data) {
        return GSON.toJson(data);
    }

    public static MobDropConfigData fromJson(String json) {
        MobDropConfigData parsed = GSON.fromJson(json, MobDropConfigData.class);
        if (parsed == null) {
            return MobDropConfigData.createDefault();
        }
        parsed.sanitize();
        return parsed;
    }

    /** 加载或初始化默认 JSON 配置文件。 */
    public static synchronized MobDropConfigData loadOrCreate() {
        return loadOrCreate(configPath());
    }

    public static synchronized MobDropConfigData loadOrCreate(Path path) {
        try {
            if (Files.notExists(path)) {
                MobDropConfigData defaults = MobDropConfigData.createDefault();
                writeAtomic(path, defaults);
                current = defaults;
                MobDropMod.LOGGER.info("[{}] 已生成默认配置文件：{}", MobDropMod.MODID, path);
                return current;
            }
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            MobDropConfigData parsed = fromJson(raw);
            current = parsed;
            MobDropMod.LOGGER.info("[{}] 已加载配置文件：{}（共 {} 条规则，防刷怪塔={}）",
                    MobDropMod.MODID, path, parsed.rules.size(), parsed.antiFarm.enabled);
            return current;
        } catch (IOException | JsonParseException e) {
            MobDropMod.LOGGER.error("[{}] 读取配置文件失败（{}），回退使用当前/默认配置", MobDropMod.MODID, path, e);
            if (current == null) {
                current = MobDropConfigData.createDefault();
            }
            return current;
        }
    }

    public static synchronized MobDropConfigData save(MobDropConfigData updated) {
        return save(configPath(), updated);
    }

    public static synchronized MobDropConfigData save(Path path, MobDropConfigData updated) {
        MobDropConfigData sanitized = (updated == null ? MobDropConfigData.createDefault() : updated.copy());
        sanitized.sanitize();
        try {
            writeAtomic(path, sanitized);
        } catch (IOException e) {
            MobDropMod.LOGGER.error("[{}] 保存配置文件失败：{}", MobDropMod.MODID, path, e);
        }
        current = sanitized;
        return current;
    }

    public static synchronized MobDropConfigData resetToDefault() {
        return save(configPath(), MobDropConfigData.createDefault());
    }

    private static void writeAtomic(Path path, MobDropConfigData data) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
        Files.writeString(tmp, toJson(data) + "\n", StandardCharsets.UTF_8);
        try {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
