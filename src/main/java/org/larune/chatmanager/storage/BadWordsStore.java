package org.larune.chatmanager.storage;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

public final class BadWordsStore {

    private final JavaPlugin plugin;
    private final File file;

    private List<String> wordsLower = new ArrayList<>();
    private List<String> wordsSkeleton = new ArrayList<>();

    public BadWordsStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "badwords.yml");
    }

    public void load() {
        if (!file.exists()) {
            plugin.getLogger().warning("badwords.yml bulunamadı, küfür filtresi listesi boş kalacak.");
            wordsLower = new ArrayList<>();
            wordsSkeleton = new ArrayList<>();
            return;
        }

        FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        List<String> list = cfg.getStringList("badwords");

        List<String> outLower = new ArrayList<>();
        List<String> outSkel = new ArrayList<>();

        for (String w : list) {
            if (w == null) continue;
            String x = w.trim().toLowerCase(Locale.ROOT);
            if (x.isBlank()) continue;

            outLower.add(x);
            outSkel.add(toSkeleton(x));
        }

        wordsLower = outLower;
        wordsSkeleton = outSkel;
        plugin.getLogger().info("BadWords yüklendi: " + wordsLower.size() + " kelime");
    }

    public List<String> getWordsLower() {
        return wordsLower;
    }

    public List<String> getWordsSkeleton() {
        return wordsSkeleton;
    }

    // Ayraçları atıp sadece harf/rakam bırakan “iskelet” (obfuscation yakalar)
    private String toSkeleton(String s) {
        if (s == null) return "";
        String x = s.toLowerCase(Locale.ROOT);

        // Türkçe harf sadeleştirme
        x = x.replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i')
                .replace('ö', 'o').replace('ş', 's').replace('ü', 'u');

        // Leet normalize (basit)
        x = x.replace('0', 'o').replace('1', 'i').replace('3', 'e')
                .replace('4', 'a').replace('5', 's').replace('7', 't');

        // Sadece a-z0-9 kalsın
        StringBuilder sb = new StringBuilder(x.length());
        for (int i = 0; i < x.length(); i++) {
            char c = x.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) sb.append(c);
        }
        return sb.toString();
    }
}
