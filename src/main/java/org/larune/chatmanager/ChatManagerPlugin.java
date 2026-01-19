package org.larune.chatmanager;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.larune.chatmanager.command.ChatManagerCommand;
import org.larune.chatmanager.listener.ChatListener;
import org.larune.chatmanager.logging.ChatLogger;
import org.larune.chatmanager.storage.BadWordsStore;
import org.larune.chatmanager.storage.FirstJoinStore;

public final class ChatManagerPlugin extends JavaPlugin {

    private Economy economy;
    private FirstJoinStore firstJoinStore;
    private ChatLogger chatLogger;
    private BadWordsStore badWordsStore;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        // badwords.yml’yi data folder’a kopyala (yoksa)
        saveResource("badwords.yml", false);

        if (!setupEconomy()) {
            getLogger().severe("Vault Economy bulunamadı! Plugin kapatılıyor.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        this.firstJoinStore = new FirstJoinStore(this);
        this.firstJoinStore.load();

        this.chatLogger = new ChatLogger(this);
        this.chatLogger.reloadFromConfig();

        this.badWordsStore = new BadWordsStore(this);
        this.badWordsStore.load();

        Bukkit.getPluginManager().registerEvents(
                new ChatListener(this, economy, firstJoinStore, chatLogger, badWordsStore),
                this
        );

        PluginCommand cmd = getCommand("chatmanager");
        if (cmd != null) {
            ChatManagerCommand executor = new ChatManagerCommand(this);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        getLogger().info("ChatManager aktif. Vault Economy: " + economy.getName());
    }

    @Override
    public void onDisable() {
        if (firstJoinStore != null) firstJoinStore.save();
        if (chatLogger != null) chatLogger.close();
    }

    public void doReload() {
        reloadConfig();
        if (firstJoinStore != null) firstJoinStore.load();
        if (chatLogger != null) chatLogger.reloadFromConfig();
        if (badWordsStore != null) badWordsStore.load();
    }

    private boolean setupEconomy() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) return false;
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null) return false;
        economy = rsp.getProvider();
        return economy != null;
    }

    public Economy getEconomy() {
        return economy;
    }

    public BadWordsStore getBadWordsStore() {
        return badWordsStore;
    }
}
