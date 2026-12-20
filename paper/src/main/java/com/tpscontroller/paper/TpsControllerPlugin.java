package com.tpscontroller.paper;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * TPS Controller для Paper.
 *
 * /tps                — показать TPS и режим
 * /tps set <tps>      — установить TPS (1..20)
 * /tps reset          — вернуть стандартные 20 TPS
 * /tps mode lag|slow  — режим: лаги (как перегруженный сервер) или плавное замедление
 *
 * Настройки сохраняются в config.yml.
 */
public final class TpsControllerPlugin extends JavaPlugin implements TabExecutor, Listener {
    private static final float DEFAULT_TPS = 20.0f;
    private static final float MIN_TPS = 1.0f;
    private static final float MAX_TPS = 20.0f;

    private volatile float targetTps = DEFAULT_TPS;
    private volatile Mode mode = Mode.LAG;

    private final long[] tickEnds = new long[100];
    private int tickCount;

    @Override
    public void onEnable() {
        if (!isSupported()) {
            getLogger().severe("Плагин работает только на Paper 26.4 – 26.4.1, а сервер версии "
                    + Bukkit.getMinecraftVersion() + ". Плагин выключен.");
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

        float saved = (float) getConfig().getDouble("tps", DEFAULT_TPS);
        targetTps = Float.isNaN(saved) ? DEFAULT_TPS : Math.max(MIN_TPS, Math.min(MAX_TPS, saved));
        mode = Mode.parse(getConfig().getString("mode"));

        getServer().getPluginManager().registerEvents(this, this);

        // Применяем после полного запуска сервера.
        Bukkit.getScheduler().runTask(this, () -> {
            apply();
            if (targetTps != DEFAULT_TPS) {
                getLogger().info("Восстановлен TPS: " + format(targetTps) + " (режим: " + mode.title + ")");
            }
        });
    }

    @Override
    public void onDisable() {
        if (isSupported()) {
            Bukkit.getServerTickManager().setTickRate(DEFAULT_TPS);
        }
    }

    /**
     * В режиме лагов тик искусственно длится дольше, а клиенты об этом не знают:
     * получаются настоящие лаги (откаты, телепорты мобов, задержка блоков).
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        if (mode == Mode.LAG && targetTps < DEFAULT_TPS) {
            double remainingMs = 1000.0 / targetTps - event.getTickDuration();
            if (remainingMs > 0) {
                long nanos = (long) (remainingMs * 1_000_000.0);
                try {
                    Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        tickEnds[tickCount % tickEnds.length] = System.nanoTime();
        tickCount++;
    }

    /** В режиме лагов скорость игры остаётся 20, а тормозит сам сервер; в режиме замедления — наоборот. */
    private void apply() {
        Bukkit.getServerTickManager().setTickRate(mode == Mode.SLOW ? targetTps : DEFAULT_TPS);
    }

    private double actualTps() {
        int n = Math.min(tickCount, tickEnds.length);
        if (n < 2) {
            return DEFAULT_TPS;
        }
        long newest = tickEnds[(tickCount - 1) % tickEnds.length];
        long oldest = tickEnds[(tickCount - n) % tickEnds.length];
        return Math.min(DEFAULT_TPS, (n - 1) * 1_000_000_000.0 / (newest - oldest));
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

    /** Поддерживаемые версии: 26.4 и 26.4.1. */
    private static boolean isSupported() {
        String version = Bukkit.getMinecraftVersion();
        return version.equals("26.4") || version.equals("26.4.1");
    }


    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(ChatColor.GREEN + "Целевой TPS: " + ChatColor.WHITE + format(targetTps)
                    + ChatColor.GRAY + " | " + ChatColor.GREEN + "Фактический: " + ChatColor.WHITE + String.format(Locale.ROOT, "%.1f", actualTps())
                    + ChatColor.GRAY + " | " + ChatColor.GREEN + "Режим: " + ChatColor.WHITE + mode.title);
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
            case "mode" -> {
                if (args.length < 2) {
                    sender.sendMessage(ChatColor.GREEN + "Режим: " + ChatColor.WHITE + mode.title + ChatColor.GRAY + " — " + mode.description);
                    sender.sendMessage(ChatColor.GRAY + "Переключить: /" + label + " mode lag | /" + label + " mode slow");
                    return true;
                }
                Mode newMode = switch (args[1].toLowerCase(Locale.ROOT)) {
                    case "lag" -> Mode.LAG;
                    case "slow" -> Mode.SLOW;
                    default -> null;
                };
                if (newMode == null) {
                    sender.sendMessage(ChatColor.RED + "Режимы: lag (лаги) или slow (замедление)");
                    return true;
                }
                mode = newMode;
                apply();
                save();
                sender.sendMessage(ChatColor.GREEN + "Режим: " + ChatColor.WHITE + newMode.title + ChatColor.GRAY + " — " + newMode.description);
                getLogger().info(sender.getName() + " включил режим: " + newMode.title);
            }
            default -> sender.sendMessage(ChatColor.RED + "Использование: /" + label + " [set <tps>|reset|mode <lag|slow>]");
        }
        return true;
    }

    private void setTps(CommandSender sender, float tps) {
        targetTps = tps;
        apply();
        save();
        sender.sendMessage(ChatColor.GREEN + "TPS сервера установлен на " + ChatColor.WHITE + format(tps)
                + ChatColor.GRAY + " (режим: " + mode.title + ")");
        getLogger().info(sender.getName() + " установил TPS: " + format(tps));
    }

    private void save() {
        getConfig().set("tps", (double) targetTps);
        getConfig().set("mode", mode.name().toLowerCase(Locale.ROOT));
        saveConfig();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = List.of();
        if (args.length == 1) {
            options = List.of("set", "reset", "mode");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            options = List.of("1", "5", "10", "15", "20");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mode")) {
            options = List.of("lag", "slow");
        }
        List<String> result = new ArrayList<>();
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        for (String option : options) {
            if (option.startsWith(prefix)) {
                result.add(option);
            }
        }
        return result;
    }

    private static String format(float tps) {
        return tps == Math.floor(tps) ? String.valueOf((int) tps) : String.valueOf(tps);
    }

    private enum Mode {
        LAG("лаги", "сервер тормозит как перегруженный: откаты, телепорты мобов, задержка блоков"),
        SLOW("замедление", "игра плавно идёт медленнее, как замедленная съёмка");

        final String title;
        final String description;

        Mode(String title, String description) {
            this.title = title;
            this.description = description;
        }

        static Mode parse(String value) {
            return "slow".equalsIgnoreCase(value) ? SLOW : LAG;
        }
    }
}
