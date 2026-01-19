package org.larune.chatmanager.storage;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class FirstJoinStore {

    private final JavaPlugin plugin;
    private final File file;
    private FileConfiguration cfg;

    private final Map<UUID, LocalDate> firstJoinMap = new HashMap<>();

    public FirstJoinStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "firstjoin.yml");
    }

    public void load() {
        if (!file.exists()) {
            plugin.getDataFolder().mkdirs();
            cfg = new YamlConfiguration();
            save(); // boş dosya oluştur
            return;
        }

        cfg = YamlConfiguration.loadConfiguration(file);
        firstJoinMap.clear();

        if (cfg.isConfigurationSection("players")) {
            for (String key : cfg.getConfigurationSection("players").getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    String dateStr = cfg.getString("players." + key);
                    if (dateStr != null && !dateStr.isBlank()) {
                        firstJoinMap.put(uuid, LocalDate.parse(dateStr));
                    }
                } catch (Exception ignored) {
                    // Bozuk kayıt varsa pas geç
                }
            }
        }
    }

    public void save() {
        if (cfg == null) cfg = new YamlConfiguration();

        cfg.set("players", null);
        for (Map.Entry<UUID, LocalDate> e : firstJoinMap.entrySet()) {
            cfg.set("players." + e.getKey().toString(), e.getValue().toString()); // ISO-8601
        }

        try {
            cfg.save(file);
        } catch (IOException ex) {
            plugin.getLogger().severe("firstjoin.yml kaydedilemedi: " + ex.getMessage());
        }
    }

    public LocalDate getOrCreate(UUID uuid) {
        LocalDate existing = firstJoinMap.get(uuid);
        if (existing != null) return existing;

        LocalDate now = LocalDate.now();
        firstJoinMap.put(uuid, now);
        return now;
    }
}
