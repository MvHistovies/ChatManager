package org.larune.chatmanager.logging;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.larune.chatmanager.logging.discord.DiscordWebhookClient;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

public final class ChatLogger {

    private final JavaPlugin plugin;

    private boolean fileEnabled;
    private String folder;
    private String pattern;

    private boolean discordEnabled;
    private String webhookUrl;
    private String discordUsername;
    private String discordFormat;

    private LocalDate currentDate;
    private BufferedWriter writer;

    private final DiscordWebhookClient discordClient = new DiscordWebhookClient();

    public ChatLogger(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public synchronized void reloadFromConfig() {
        this.fileEnabled = plugin.getConfig().getBoolean("logging.file.enabled", true);
        this.folder = plugin.getConfig().getString("logging.file.folder", "logs");
        this.pattern = plugin.getConfig().getString("logging.file.pattern", "chat-%date%.log");

        this.discordEnabled = plugin.getConfig().getBoolean("logging.discord.enabled", false);
        this.webhookUrl = plugin.getConfig().getString("logging.discord.webhookUrl", "");
        this.discordUsername = plugin.getConfig().getString("logging.discord.username", "ChatManager");
        this.discordFormat = plugin.getConfig().getString("logging.discord.format", "**{player}**: {message}");

        rotateIfNeeded(LocalDate.now());
    }

    public void log(String playerName, String messagePlain) {
        // AsyncChatEvent içinden de çağrılır; IO’yu minimize ediyoruz
        LocalDate today = LocalDate.now();
        synchronized (this) {
            rotateIfNeeded(today);
            if (fileEnabled && writer != null) {
                try {
                    String line = "[" + java.time.LocalTime.now().withNano(0) + "] " + playerName + ": " + messagePlain;
                    writer.write(line);
                    writer.newLine();
                    writer.flush();
                } catch (Exception e) {
                    plugin.getLogger().warning("Chat log yazılamadı: " + e.getMessage());
                }
            }
        }

        if (discordEnabled && webhookUrl != null && !webhookUrl.isBlank()) {
            String content = discordFormat
                    .replace("{player}", playerName)
                    .replace("{message}", messagePlain);

            // Discord’a async gönder
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    discordClient.send(webhookUrl, discordUsername, content);
                } catch (Exception e) {
                    plugin.getLogger().warning("Discord webhook gönderilemedi: " + e.getMessage());
                }
            });
        }
    }

    private void rotateIfNeeded(LocalDate date) {
        if (!fileEnabled) {
            closeQuietly();
            currentDate = date;
            return;
        }

        if (currentDate == null || !currentDate.equals(date) || writer == null) {
            closeQuietly();
            currentDate = date;

            try {
                File dir = new File(plugin.getDataFolder(), folder);
                if (!dir.exists()) dir.mkdirs();

                String dateStr = date.format(DateTimeFormatter.ISO_LOCAL_DATE);
                String fileName = pattern.replace("%date%", dateStr);

                File f = new File(dir, fileName);
                writer = new BufferedWriter(new FileWriter(f, StandardCharsets.UTF_8, true));
            } catch (Exception e) {
                plugin.getLogger().warning("Log dosyası açılamadı: " + e.getMessage());
                writer = null;
            }
        }
    }

    public synchronized void close() {
        closeQuietly();
    }

    private void closeQuietly() {
        try {
            if (writer != null) writer.close();
        } catch (Exception ignored) {
        } finally {
            writer = null;
        }
    }
}
