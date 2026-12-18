package com.tpscontroller.paper;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * TPS Controller для Paper.
 *
 * /tps            — показать текущий TPS
 * /tps set <tps>  — установить TPS (1..10000), сохраняется в config.yml
 * /tps reset      — вернуть стандартные 20 TPS
 */
public final class TpsControllerPlugin extends JavaPlugin implements TabExecutor {
    private static final float DEFAULT_TPS = 20.0f;
    private static final float MIN_TPS = 1.0f;
    private static final float MAX_TPS = 10000.0f;

    @Override
    public void onEnable() {
        if (!isSupported()) {
            getLogger().severe("Этой версии сервера не хватает API для смены TPS. Нужен Paper 1.20.4 или новее.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        PluginCommand command = getCommand("tps");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
            // В Paper есть встроенная /tps (только показ). Заменяем её своей,
            // иначе наша команда доступна только как /tpscontroller:tps.
            // Делаем это после полной загрузки сервера.
            Bukkit.getScheduler().runTask(this, () -> overrideBuiltinTps(command));
        }

        float saved = clamp((float) getConfig().getDouble("tps", DEFAULT_TPS));
        if (saved != DEFAULT_TPS) {
            // Применяем после полного запуска сервера.
            Bukkit.getScheduler().runTask(this, () -> {
                Bukkit.getServerTickManager().setTickRate(saved);
                getLogger().info("Восстановлен TPS: " + format(saved));
            });
        }
    }

    private void overrideBuiltinTps(PluginCommand command) {
        try {
            Map<String, Command> known = Bukkit.getCommandMap().getKnownCommands();
            Command current = known.get("tps");
            if (current != command) {
                known.remove("tps");
                known.put("tps", command);
                Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
            }
        } catch (Throwable t) {
            getLogger().warning("Не удалось заменить встроенную /tps, используйте /tpscontroller:tps (" + t + ")");
        }
    }

    private static boolean isSupported() {
        try {
            Bukkit.class.getMethod("getServerTickManager");
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            showTps(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "set" -> {
                if (args.length < 2) {
                    sender.sendMessage(ChatColor.RED + "Использование: /" + label + " set <" + format(MIN_TPS) + "-" + format(MAX_TPS) + ">");
                    return true;
                }
                float tps;
                try {
                    tps = Float.parseFloat(args[1].replace(',', '.'));
                } catch (NumberFormatException e) {
                    sender.sendMessage(ChatColor.RED + "Это не число: " + args[1]);
                    return true;
                }
                if (Float.isNaN(tps) || tps < MIN_TPS || tps > MAX_TPS) {
                    sender.sendMessage(ChatColor.RED + "TPS должен быть от " + format(MIN_TPS) + " до " + format(MAX_TPS));
                    return true;
                }
                setTps(sender, tps);
            }
            case "reset" -> setTps(sender, DEFAULT_TPS);
            default -> sender.sendMessage(ChatColor.RED + "Использование: /" + label + " [set <tps>|reset]");
        }
        return true;
    }

    private void showTps(CommandSender sender) {
        float target = Bukkit.getServerTickManager().getTickRate();
        double mspt = Bukkit.getAverageTickTime();
        double actual = mspt > 0 ? Math.min(target, 1000.0 / mspt) : target;
        sender.sendMessage(ChatColor.GREEN + "Целевой TPS: " + ChatColor.WHITE + format(target)
                + ChatColor.GRAY + " | " + ChatColor.GREEN + "Фактический: " + ChatColor.WHITE + String.format(Locale.ROOT, "%.1f", actual)
                + ChatColor.GRAY + " (" + String.format(Locale.ROOT, "%.2f", mspt) + " мс/тик)");
    }

    private void setTps(CommandSender sender, float tps) {
        Bukkit.getServerTickManager().setTickRate(tps);
        getConfig().set("tps", (double) tps);
        saveConfig();
        String message = ChatColor.GREEN + "TPS сервера установлен на " + ChatColor.WHITE + format(tps);
        sender.sendMessage(message);
        getLogger().info(sender.getName() + " установил TPS: " + format(tps));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> result = new ArrayList<>();
        if (args.length == 1) {
            for (String option : List.of("set", "reset")) {
                if (option.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    result.add(option);
                }
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            for (String option : List.of("10", "20", "40", "60", "100")) {
                if (option.startsWith(args[1])) {
                    result.add(option);
                }
            }
        }
        return result;
    }

    private static float clamp(float tps) {
        if (Float.isNaN(tps)) {
            return DEFAULT_TPS;
        }
        return Math.max(MIN_TPS, Math.min(MAX_TPS, tps));
    }

    private static String format(float tps) {
        return tps == Math.floor(tps) ? String.valueOf((int) tps) : String.valueOf(tps);
    }
}
