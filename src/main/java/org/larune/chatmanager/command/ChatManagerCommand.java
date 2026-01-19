package org.larune.chatmanager.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.larune.chatmanager.ChatManagerPlugin;

import java.util.Collections;
import java.util.List;

public final class ChatManagerCommand implements CommandExecutor, TabCompleter {

    private final ChatManagerPlugin plugin;

    public ChatManagerCommand(ChatManagerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender,
                             @NotNull Command command,
                             @NotNull String label,
                             @NotNull String[] args) {

        if (!sender.hasPermission("chatmanager.admin")) {
            sender.sendMessage("§cYetkin yok.");
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.doReload();
            sender.sendMessage("§aChatManager reload edildi.");
            return true;
        }

        sender.sendMessage("§eKullanım: /chatmanager reload");
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender,
                                                @NotNull Command command,
                                                @NotNull String alias,
                                                @NotNull String[] args) {
        if (args.length == 1) {
            return Collections.singletonList("reload");
        }
        return Collections.emptyList();
    }
}
