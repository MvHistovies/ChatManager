package org.larune.chatmanager.listener;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.larune.chatmanager.ChatManagerPlugin;
import org.larune.chatmanager.logging.ChatLogger;
import org.larune.chatmanager.storage.BadWordsStore;
import org.larune.chatmanager.storage.FirstJoinStore;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class ChatListener implements Listener {

    private final ChatManagerPlugin plugin;
    private final Economy economy;
    private final FirstJoinStore firstJoinStore;
    private final ChatLogger chatLogger;
    private final BadWordsStore badWordsStore;

    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacyAmpersand();
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();

    // Cooldown
    private final Map<UUID, Long> lastChatAt = new ConcurrentHashMap<>();
    // Spam (son mesaj)
    private final Map<UUID, LastMessage> lastMessage = new ConcurrentHashMap<>();
    // Mention cooldown
    private final Map<UUID, Long> lastMentionAt = new ConcurrentHashMap<>();

    // IP yakalama (pratik)
    private static final Pattern IP_PATTERN = Pattern.compile("(?<!\\d)(\\d{1,3}\\.){3}\\d{1,3}(?!\\d)");
    // Domain yakalama (normal yazım)
    private static final Pattern DOMAIN_PATTERN = Pattern.compile("(?i)\\b([a-z0-9-]+\\.)+(com|net|org|gg|ru|tr|xyz|site|store|me|io|co|dev|info|app)\\b");
    // Discord invite
    private static final Pattern DISCORD_INVITE = Pattern.compile("(?i)\\b(discord\\.gg|discord\\.com/invite)\\b");

    public ChatListener(ChatManagerPlugin plugin,
                        Economy economy,
                        FirstJoinStore firstJoinStore,
                        ChatLogger chatLogger,
                        BadWordsStore badWordsStore) {
        this.plugin = plugin;
        this.economy = economy;
        this.firstJoinStore = firstJoinStore;
        this.chatLogger = chatLogger;
        this.badWordsStore = badWordsStore;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncChatEvent event) {
        Player p = event.getPlayer();

        // Orijinal mesaj (plain)
        String msgPlainOriginal = plain.serialize(event.message());
        // Filtrelenmiş/işlenecek mesaj
        String msgPlain = msgPlainOriginal;

        // 0) Filtreler (Küfür / Reklam / Caps) -> önce
        if (plugin.getConfig().getBoolean("filters.enabled", true)) {

            // 0.1) Reklam filtresi (BLOCK) - allowlist + obfuscation
            if (plugin.getConfig().getBoolean("filters.advertising.enabled", true)) {
                boolean blockIp = plugin.getConfig().getBoolean("filters.advertising.blockIp", true);
                boolean blockDomains = plugin.getConfig().getBoolean("filters.advertising.blockDomains", true);
                boolean blockDiscord = plugin.getConfig().getBoolean("filters.advertising.blockDiscordInvites", true);

                if (isAdvertising(msgPlain, blockIp, blockDomains, blockDiscord)) {
                    String m = n(plugin.getConfig().getString("filters.advertising.messageBlocked",
                            "&cReklam içeren mesaj gönderemezsin."));
                    p.sendMessage(legacy.deserialize(m));
                    event.setCancelled(true);
                    return;
                }
            }

            // 0.2) Küfür filtresi (CENSOR/BLOCK) - obfuscation dahil
            if (plugin.getConfig().getBoolean("filters.profanity.enabled", true)) {
                String mode = n(plugin.getConfig().getString("filters.profanity.mode", "CENSOR")).toUpperCase(Locale.ROOT);
                String censorChar = n(plugin.getConfig().getString("filters.profanity.censorChar", "*"));
                if (censorChar.isEmpty()) censorChar = "*";

                boolean contains = containsBadWordAdvanced(msgPlain);

                if (contains) {
                    if ("BLOCK".equals(mode)) {
                        String m = n(plugin.getConfig().getString("filters.profanity.messageBlocked",
                                "&cMesajın uygunsuz içerik nedeniyle engellendi."));
                        p.sendMessage(legacy.deserialize(m));
                        event.setCancelled(true);
                        return;
                    } else {
                        msgPlain = censorBadWordsAdvanced(msgPlain, censorChar);
                        String m = plugin.getConfig().getString("filters.profanity.messageCensored",
                                "&eMesajındaki bazı kelimeler sansürlendi.");
                        if (m != null && !m.isBlank()) p.sendMessage(legacy.deserialize(m));
                    }
                }
            }

            // 0.3) Caps kontrolü (BLOCK / LOWER)
            if (plugin.getConfig().getBoolean("caps.enabled", true)) {
                int minLen = plugin.getConfig().getInt("caps.minLength", 8);
                double maxRatio = plugin.getConfig().getDouble("caps.maxUppercaseRatio", 0.65);
                String mode = n(plugin.getConfig().getString("caps.mode", "LOWER")).toUpperCase(Locale.ROOT);

                if (msgPlain.length() >= minLen) {
                    double ratio = uppercaseRatio(msgPlain);
                    if (ratio > maxRatio) {
                        if ("BLOCK".equals(mode)) {
                            String m = n(plugin.getConfig().getString("caps.messageBlocked", "&cCaps kullanımı engellendi."));
                            p.sendMessage(legacy.deserialize(m));
                            event.setCancelled(true);
                            return;
                        } else {
                            msgPlain = msgPlain.toLowerCase(new Locale("tr", "TR"));
                            String m = plugin.getConfig().getString("caps.messageLowered", "&eCaps mesajın düzeltildi.");
                            if (m != null && !m.isBlank()) p.sendMessage(legacy.deserialize(m));
                        }
                    }
                }
            }
        }

        // 1) Chat cooldown
        if (plugin.getConfig().getBoolean("cooldown.enabled", true)) {
            String bypassPerm = plugin.getConfig().getString("cooldown.bypassPermission", "chatmanager.cooldown.bypass");
            if (bypassPerm == null) bypassPerm = "chatmanager.cooldown.bypass";

            if (!p.hasPermission(bypassPerm)) {
                double seconds = getCooldownSeconds(p);
                long now = System.currentTimeMillis();
                long last = lastChatAt.getOrDefault(p.getUniqueId(), 0L);
                long diffMs = now - last;

                long needMs = (long) (seconds * 1000.0);
                if (diffMs < needMs) {
                    double remain = (needMs - diffMs) / 1000.0;

                    String m = plugin.getConfig().getString(
                            "cooldown.message",
                            "&cYavaş! &7Tekrar yazmak için &e{seconds}s &7bekle."
                    );
                    if (m == null) m = "&cYavaş! &7Tekrar yazmak için &e{seconds}s &7bekle.";

                    p.sendMessage(legacy.deserialize(
                            m.replace("{seconds}", String.format(Locale.US, "%.1f", remain))
                    ));

                    event.setCancelled(true);
                    return;
                }

                lastChatAt.put(p.getUniqueId(), now);
            }
        }

        // 2) Spam protection (aynı mesaj tekrar)
        if (plugin.getConfig().getBoolean("spamProtection.enabled", true)) {
            int repeatBlock = plugin.getConfig().getInt("spamProtection.repeatBlockSeconds", 8);
            String normalized = normalizeForSpam(msgPlain);

            LastMessage lm = lastMessage.get(p.getUniqueId());
            long now = System.currentTimeMillis();

            if (lm != null) {
                long diff = now - lm.timeMs;
                if (diff < repeatBlock * 1000L && normalized.equals(lm.normalizedMessage)) {
                    String m = plugin.getConfig().getString(
                            "spamProtection.messageRepeat",
                            "&cSpam algılandı. &7Aynı mesajı çok hızlı tekrar edemezsin."
                    );
                    if (m == null) m = "&cSpam algılandı. &7Aynı mesajı çok hızlı tekrar edemezsin.";

                    p.sendMessage(legacy.deserialize(m));
                    event.setCancelled(true);
                    return;
                }
            }
            lastMessage.put(p.getUniqueId(), new LastMessage(normalized, now));
        }

        // 3) Mesajı yayınlamadan önce: filtrelenmiş msgPlain'i event'e kesin uygula
        Component processedMessage;
        if (plugin.getConfig().getBoolean("mention.enabled", true)) {
            processedMessage = applyMentionsAndAutoAt(p, msgPlain);
        } else {
            processedMessage = legacy.deserialize(msgPlain);
        }
        event.message(processedMessage);

        // 4) Prefix (isim hover + click /msg)
        LocalDate firstJoin = firstJoinStore.getOrCreate(p.getUniqueId());
        double bal = economy.getBalance(p);
        int ticks = p.getStatistic(Statistic.PLAY_ONE_MINUTE);

        String balanceFormatted = formatBalance(bal);
        String playtime = formatPlaytimeFromTicks(ticks);

        String leftBracket = n(plugin.getConfig().getString("chat.leftBracket", "&8["));
        String rightBracket = n(plugin.getConfig().getString("chat.rightBracket", "&8]"));
        String nameColor = n(plugin.getConfig().getString("chat.nameColor", "&a"));
        String sep = n(plugin.getConfig().getString("chat.separatorAfterName", "&7 "));

        String hoverTitle = n(plugin.getConfig().getString("hover.title", "&a&lOyuncu Bilgisi"));
        String line1 = n(plugin.getConfig().getString("hover.line1", "&7Oyuncu: &f{player}"));
        String line2 = n(plugin.getConfig().getString("hover.line2", "&7Bakiye: &e{balance}"));
        String line3 = n(plugin.getConfig().getString("hover.line3", "&7İlk Giriş: &b{first_join}"));
        String line4 = n(plugin.getConfig().getString("hover.line4", "&7Aktiflik: &d{playtime}"));
        String footer = n(plugin.getConfig().getString("hover.footer", "&8(Tıkla: /msg {player})"));

        String datePattern = plugin.getConfig().getString("date.format", "dd.MM.yyyy");
        DateTimeFormatter dtf = DateTimeFormatter.ofPattern(datePattern == null ? "dd.MM.yyyy" : datePattern, new Locale("tr", "TR"));
        String firstJoinFormatted = firstJoin.format(dtf);

        String hoverText =
                hoverTitle + "\n" +
                        apply(line1, p.getName(), balanceFormatted, firstJoinFormatted, playtime) + "\n" +
                        apply(line2, p.getName(), balanceFormatted, firstJoinFormatted, playtime) + "\n" +
                        apply(line3, p.getName(), balanceFormatted, firstJoinFormatted, playtime) + "\n" +
                        apply(line4, p.getName(), balanceFormatted, firstJoinFormatted, playtime) + "\n" +
                        apply(footer, p.getName(), balanceFormatted, firstJoinFormatted, playtime);

        Component hoverComponent = legacy.deserialize(hoverText);

        String suggest = "/msg " + p.getName() + " ";
        Component nameComponent = legacy.deserialize(nameColor + p.getName())
                .hoverEvent(HoverEvent.showText(hoverComponent))
                .clickEvent(ClickEvent.suggestCommand(suggest));

        Component prefix = legacy.deserialize(leftBracket)
                .append(nameComponent)
                .append(legacy.deserialize(rightBracket));

        event.renderer((source, sourceDisplayName, msg, viewer) ->
                prefix.append(legacy.deserialize(sep)).append(msg)
        );

        // 5) Log (filtrelenmiş plain)
        if (chatLogger != null) {
            chatLogger.log(p.getName(), msgPlain);
        }
    }

    // -------------------- Mention + Auto-@ + Mention Cooldown --------------------

    private Component applyMentionsAndAutoAt(Player from, String msgPlain) {
        String mentionColor = n(plugin.getConfig().getString("mention.color", "&b"));
        boolean autoAtEnabled = plugin.getConfig().getBoolean("mention.autoAt.enabled", true);
        boolean allowSelf = plugin.getConfig().getBoolean("mention.autoAt.allowSelf", false);

        // Mention cooldown config: mention.cooldown.*
        boolean mcdEnabled = plugin.getConfig().getBoolean("mention.cooldown.enabled", true);
        double mcdSeconds = plugin.getConfig().getDouble("mention.cooldown.seconds", 6.0);
        int maxMentionsPerMessage = plugin.getConfig().getInt("mention.cooldown.maxMentionsPerMessage", 3);
        String bypassPerm = n(plugin.getConfig().getString("mention.cooldown.bypassPermission", "chatmanager.mentioncooldown.bypass"));
        String mcdMessage = n(plugin.getConfig().getString("mention.cooldown.message",
                "&cEtiket çok hızlı! &7Tekrar etiket için &e{seconds}s &7bekle."));

        // Bildirim
        boolean soundEnabled = plugin.getConfig().getBoolean("mention.sound.enabled", true);
        String soundName = plugin.getConfig().getString("mention.sound.name", "ENTITY_EXPERIENCE_ORB_PICKUP");
        float vol = (float) plugin.getConfig().getDouble("mention.sound.volume", 1.0);
        float pitch = (float) plugin.getConfig().getDouble("mention.sound.pitch", 1.2);

        String notifyMode = n(plugin.getConfig().getString("mention.notify.mode", "TITLE")).toUpperCase(Locale.ROOT);
        String notifyTitle = n(plugin.getConfig().getString("mention.notify.title", "&b&lETIKET!"));
        String notifySubtitle = n(plugin.getConfig().getString("mention.notify.subtitle", "&f{from} &7seni etiketledi."));
        int fadeInTicks = plugin.getConfig().getInt("mention.notify.fadeInTicks", 5);
        int stayTicks = plugin.getConfig().getInt("mention.notify.stayTicks", 35);
        int fadeOutTicks = plugin.getConfig().getInt("mention.notify.fadeOutTicks", 10);

        List<Player> online = new ArrayList<>(plugin.getServer().getOnlinePlayers());

        Component out = Component.empty();
        Set<UUID> notified = new HashSet<>();

        int mentionsUsed = 0;
        boolean anyMention = false;

        int i = 0;
        while (i < msgPlain.length()) {
            char c = msgPlain.charAt(i);

            // @ mention
            if (c == '@') {
                int start = i;
                int j = i + 1;
                while (j < msgPlain.length()) {
                    char cj = msgPlain.charAt(j);
                    if (Character.isLetterOrDigit(cj) || cj == '_') j++;
                    else break;
                }

                String raw = msgPlain.substring(start, j);
                String key = raw.length() > 1 ? raw.substring(1) : "";

                Player target = key.isBlank() ? null : findMentionTargetAt(key, online);
                if (target == null || (!allowSelf && target.getUniqueId().equals(from.getUniqueId()))) {
                    out = out.append(Component.text(raw));
                } else {
                    anyMention = true;

                    if (mentionsUsed >= maxMentionsPerMessage) {
                        out = out.append(Component.text(raw));
                    } else {
                        out = out.append(buildMentionComponent(mentionColor, target));
                        mentionsUsed++;
                        notifyMention(from, target, notified, soundEnabled, soundName, vol, pitch,
                                notifyMode, notifyTitle, notifySubtitle, fadeInTicks, stayTicks, fadeOutTicks);
                    }
                }

                i = j;
                continue;
            }

            // Auto-@ (exact kelime)
            if (autoAtEnabled && isWordChar(c)) {
                int start = i;
                int j = i;
                while (j < msgPlain.length() && isWordChar(msgPlain.charAt(j))) j++;
                String word = msgPlain.substring(start, j);

                Player target = findExactNameOrDisplay(word, online);
                if (target != null && (allowSelf || !target.getUniqueId().equals(from.getUniqueId()))) {
                    anyMention = true;

                    if (mentionsUsed >= maxMentionsPerMessage) {
                        out = out.append(Component.text(word));
                    } else {
                        out = out.append(buildMentionComponent(mentionColor, target));
                        mentionsUsed++;
                        notifyMention(from, target, notified, soundEnabled, soundName, vol, pitch,
                                notifyMode, notifyTitle, notifySubtitle, fadeInTicks, stayTicks, fadeOutTicks);
                    }
                } else {
                    out = out.append(Component.text(word));
                }

                i = j;
                continue;
            }

            out = out.append(Component.text(String.valueOf(c)));
            i++;
        }

        // Mention cooldown: sadece message içinde mention varsa
        if (mcdEnabled && anyMention && !from.hasPermission(bypassPerm)) {
            long now = System.currentTimeMillis();
            long last = lastMentionAt.getOrDefault(from.getUniqueId(), 0L);
            long needMs = (long) (mcdSeconds * 1000.0);
            long diff = now - last;

            if (diff < needMs) {
                double remain = (needMs - diff) / 1000.0;

                from.sendMessage(legacy.deserialize(
                        mcdMessage.replace("{seconds}", String.format(Locale.US, "%.1f", remain))
                ));

                // mention'ları düşür, düz metin kalsın
                return legacy.deserialize(msgPlain);
            }

            lastMentionAt.put(from.getUniqueId(), now);
        }

        return out;
    }

    private boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private Component buildMentionComponent(String mentionColor, Player target) {
        return legacy.deserialize(mentionColor + "@" + target.getName())
                .clickEvent(ClickEvent.suggestCommand("/msg " + target.getName() + " "))
                .hoverEvent(HoverEvent.showText(
                        legacy.deserialize("&bMesaj gönder: &f/msg " + target.getName())
                ));
    }

    private void notifyMention(Player from, Player target, Set<UUID> notified,
                               boolean soundEnabled, String soundName, float vol, float pitch,
                               String mode, String title, String subtitle,
                               int fadeInTicks, int stayTicks, int fadeOutTicks) {

        if (!notified.add(target.getUniqueId())) return;

        if (soundEnabled) {
            try {
                Sound s = Sound.valueOf(soundName == null ? "ENTITY_EXPERIENCE_ORB_PICKUP" : soundName);
                target.playSound(target.getLocation(), s, vol, pitch);
            } catch (Exception ignored) { }
        }

        String sub = subtitle.replace("{from}", from.getName());

        if ("ACTIONBAR".equalsIgnoreCase(mode)) {
            target.sendActionBar(legacy.deserialize(sub));
            return;
        }

        Title.Times times = Title.Times.times(
                ticksToDuration(fadeInTicks),
                ticksToDuration(stayTicks),
                ticksToDuration(fadeOutTicks)
        );

        target.showTitle(Title.title(
                legacy.deserialize(title),
                legacy.deserialize(sub),
                times
        ));
    }

    private Duration ticksToDuration(int ticks) {
        if (ticks < 0) ticks = 0;
        return Duration.ofMillis(ticks * 50L);
    }

    private Player findMentionTargetAt(String key, List<Player> online) {
        String k = key.toLowerCase(Locale.ROOT);

        for (Player p : online) {
            if (p.getName().equalsIgnoreCase(key)) return p;
        }
        for (Player p : online) {
            String dn = plain.serialize(p.displayName());
            if (dn.equalsIgnoreCase(key)) return p;
        }

        Player found = null;
        for (Player p : online) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(k)) {
                if (found != null) return null;
                found = p;
            }
        }
        if (found != null) return found;

        found = null;
        for (Player p : online) {
            String dn = plain.serialize(p.displayName()).toLowerCase(Locale.ROOT);
            if (dn.startsWith(k)) {
                if (found != null) return null;
                found = p;
            }
        }
        return found;
    }

    private Player findExactNameOrDisplay(String word, List<Player> online) {
        for (Player p : online) {
            if (p.getName().equalsIgnoreCase(word)) return p;
        }
        for (Player p : online) {
            String dn = plain.serialize(p.displayName());
            if (dn.equalsIgnoreCase(word)) return p;
        }
        return null;
    }

    // -------------------- Advertising (allowlist + obfuscation, soft) --------------------

    private boolean isAdvertising(String message, boolean blockIp, boolean blockDomains, boolean blockDiscord) {
        if (message == null) return false;

        String raw = message;
        String skel = toSkeleton(message);

        // Allowlist: kendi domain/marka kelimelerin geçerse reklam sayma
        List<String> allow = plugin.getConfig().getStringList("filters.advertising.allowlist");
        for (String a : allow) {
            if (a == null) continue;
            String as = toSkeleton(a);
            if (!as.isEmpty() && skel.contains(as)) return false;
        }

        // Normal yakalamalar
        if (blockIp && IP_PATTERN.matcher(raw).find()) return true;
        if (blockDomains && DOMAIN_PATTERN.matcher(raw).find()) return true;
        if (blockDiscord && DISCORD_INVITE.matcher(raw).find()) return true;

        // Obfuscation (discord)
        if (blockDiscord) {
            if (skel.contains("discordgg") || skel.contains("discordcominvite")) return true;
        }

        // Obfuscation (domain) - daha sıkı heuristik (false positive azaltır)
        if (blockDomains) {
            String[] tlds = {"com", "net", "org", "gg", "ru", "tr", "xyz", "site", "store", "io", "me", "co", "dev", "info", "app"};
            for (String tld : tlds) {
                if (looksLikeDomainSkeleton(skel, tld)) return true;
            }
        }

        return false;
    }

    private boolean looksLikeDomainSkeleton(String skel, String tld) {
        int idx = skel.indexOf(tld);
        if (idx < 0) return false;

        // tld öncesi minimum uzunluk (abccom gibi saçmaları ele)
        if (idx < 5) return false;

        // toplam da çok kısa olmasın
        if (skel.length() < 10) return false;

        // TLD genelde sona yakın olur. Çok erken bir yerdeyse (örn "comedy") false positive olabilir.
        // idx tld konumu çok erkense ele
        if (idx < skel.length() - 3 && idx < 8) return false;

        // Rakamsızsa gövde daha uzun olsun (welcomecom gibi)
        boolean hasDigit = false;
        for (int i = 0; i < idx; i++) {
            char c = skel.charAt(i);
            if (c >= '0' && c <= '9') { hasDigit = true; break; }
        }
        if (!hasDigit && idx < 9) return false;

        // Ek güvenlik: tld sonrası çok uzun uzantı yoksa daha güvenilir
        // (ör: playsendrocraftcomxxx -> şüpheli ama domain olabilir; burada engellemekte sakınca yok)
        return true;
    }

    // -------------------- Profanity (obfuscation dahil) --------------------

    private boolean containsBadWordAdvanced(String message) {
        if (message == null) return false;

        String lower = message.toLowerCase(Locale.ROOT);
        String skel = toSkeleton(message);

        List<String> badLower = badWordsStore != null ? badWordsStore.getWordsLower() : Collections.emptyList();
        List<String> badSkel = badWordsStore != null ? badWordsStore.getWordsSkeleton() : Collections.emptyList();

        for (String w : badLower) {
            if (w == null || w.isBlank()) continue;
            if (lower.contains(w)) return true;
        }

        for (String w : badSkel) {
            if (w == null || w.isBlank()) continue;
            if (skel.contains(w)) return true;
        }

        return false;
    }

    private String censorBadWordsAdvanced(String message, String censorChar) {
        if (message == null) return "";

        String out = censorBadWords(message, censorChar);

        // Obfuscation sansürü: h[^\w]*a[^\w]*r[^\w]*f pattern'i
        List<String> badLower = badWordsStore != null ? badWordsStore.getWordsLower() : Collections.emptyList();
        for (String w : badLower) {
            if (w == null) continue;
            String x = w.trim();
            if (x.length() < 2) continue;

            StringBuilder pattern = new StringBuilder("(?i)");
            for (int i = 0; i < x.length(); i++) {
                char ch = x.charAt(i);
                pattern.append(Pattern.quote(String.valueOf(ch)));
                if (i < x.length() - 1) {
                    pattern.append("[^a-zA-Z0-9ğüşöçıİĞÜŞÖÇ]*");
                }
            }

            String stars = censorChar.repeat(Math.max(1, x.length()));
            out = out.replaceAll(pattern.toString(), stars);
        }

        return out;
    }

    private String censorBadWords(String message, String censorChar) {
        List<String> bad = badWordsStore != null ? badWordsStore.getWordsLower() : Collections.emptyList();
        String out = message;

        for (String w : bad) {
            if (w == null || w.isBlank()) continue;
            String stars = censorChar.repeat(Math.max(1, w.length()));
            out = out.replaceAll("(?i)" + Pattern.quote(w), stars);
        }
        return out;
    }

    // -------------------- Skeleton normalize (reklam/küfür kaçırma önler) --------------------

    private String toSkeleton(String s) {
        if (s == null) return "";
        String x = s.toLowerCase(Locale.ROOT);

        // Türkçe sadeleştirme
        x = x.replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i')
                .replace('ö', 'o').replace('ş', 's').replace('ü', 'u');

        // Basit leet normalize
        x = x.replace('0', 'o').replace('1', 'i').replace('3', 'e')
                .replace('4', 'a').replace('5', 's').replace('7', 't');

        // sadece a-z0-9
        StringBuilder sb = new StringBuilder(x.length());
        for (int i = 0; i < x.length(); i++) {
            char c = x.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) sb.append(c);
        }
        return sb.toString();
    }

    // -------------------- Caps helpers --------------------

    private double uppercaseRatio(String s) {
        int letters = 0;
        int upper = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                letters++;
                if (Character.isUpperCase(c)) upper++;
            }
        }
        if (letters == 0) return 0.0;
        return upper / (double) letters;
    }

    // -------------------- Cooldown/Spam helpers --------------------

    private double getCooldownSeconds(Player p) {
        String vipPerm = plugin.getConfig().getString("cooldown.vipPermission", "chatmanager.cooldown.vip");
        double def = plugin.getConfig().getDouble("cooldown.defaultSeconds", 2.0);
        double vip = plugin.getConfig().getDouble("cooldown.vipSeconds", 0.75);
        if (vipPerm != null && p.hasPermission(vipPerm)) return vip;
        return def;
    }

    private String normalizeForSpam(String s) {
        if (s == null) return "";
        String x = s.trim().toLowerCase(Locale.ROOT);
        x = x.replaceAll("\\s+", " ");
        x = x.replaceAll("[^a-z0-9ğüşöçı@ _]", "");
        return x;
    }

    // -------------------- Common helpers --------------------

    private String apply(String template, String player, String balance, String firstJoin, String playtime) {
        if (template == null) template = "";
        return template
                .replace("{player}", player)
                .replace("{balance}", balance)
                .replace("{first_join}", firstJoin)
                .replace("{playtime}", playtime);
    }

    private String n(String s) {
        return s == null ? "" : s;
    }

    private String formatBalance(double value) {
        int decimals = plugin.getConfig().getInt("balance.decimals", 2);
        BigDecimal bd = BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP);

        DecimalFormat df = new DecimalFormat();
        df.setGroupingUsed(true);
        df.setMaximumFractionDigits(decimals);
        df.setMinimumFractionDigits(decimals);
        return df.format(bd.doubleValue());
    }

    private String formatPlaytimeFromTicks(int ticks) {
        long seconds = ticks / 20L;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;

        if (hours > 0) return hours + " saat " + minutes + " dk";
        if (minutes > 0) return minutes + " dk " + secs + " sn";
        return secs + " sn";
    }

    private static final class LastMessage {
        final String normalizedMessage;
        final long timeMs;

        LastMessage(String normalizedMessage, long timeMs) {
            this.normalizedMessage = normalizedMessage;
            this.timeMs = timeMs;
        }
    }
}
