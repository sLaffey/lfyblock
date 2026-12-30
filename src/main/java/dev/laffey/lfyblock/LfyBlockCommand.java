package dev.laffey.lfyblock;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Registers the op-only {@code /lfyblock} command tree (status, reload, set
 * and the world scan verify plus the portal diagnostic).
 */
public final class LfyBlockCommand {
    private static boolean registered;

    private LfyBlockCommand() {
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                registerCommands(dispatcher));
    }

    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lfyblock")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .then(Commands.literal("status")
                        .executes(LfyBlockCommand::status))
                .then(Commands.literal("reload")
                        .executes(LfyBlockCommand::reload))
                .then(Commands.literal("verify")
                        .executes(LfyBlockCommand::verify)
                        .then(Commands.literal("portal")
                                .executes(LfyBlockCommand::verifyPortal)))
                .then(Commands.literal("set")
                        .then(intKey("platformRadius", (config, value) -> config.platformRadius = value))
                        .then(intKey("netherLavaDepth", (config, value) -> config.netherLavaDepth = value))
                        .then(intKey("endKeepRadius", (config, value) -> config.endKeepRadius = value))
                        .then(boolKey("endKeepIronBars", (config, value) -> config.endKeepIronBars = value))
                        .then(boolKey("masonTradeEnabled", (config, value) -> config.masonTradeEnabled = value))
                        .then(intKey("masonFrameCost", (config, value) -> config.masonFrameCost = value))
                        .then(intKey("masonFrameCount", (config, value) -> config.masonFrameCount = value))
                        .then(intKey("masonMaxTrades", (config, value) -> config.masonMaxTrades = value))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> intKey(
            String key, java.util.function.ObjIntConsumer<LfyBlockConfig.Data> setter) {
        return Commands.literal(key)
                .then(Commands.argument("value", IntegerArgument.integer())
                        .executes(context -> {
                            int value = IntegerArgument.getInteger(context, "value");
                            LfyBlockConfig.update(config -> setter.accept(config, value));
                            return reportSet(context, key, String.valueOf(intValue(key)));
                        }));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> boolKey(
            String key, java.util.function.BiConsumer<LfyBlockConfig.Data, Boolean> setter) {
        return Commands.literal(key)
                .then(Commands.argument("value", BooleanArgument.bool())
                        .executes(context -> {
                            boolean value = BooleanArgument.getBool(context, "value");
                            LfyBlockConfig.update(config -> setter.accept(config, value));
                            return reportSet(context, key, String.valueOf(boolValue(key)));
                        }));
    }

    private static int intValue(String key) {
        LfyBlockConfig.Data config = LfyBlockConfig.get();
        return switch (key) {
            case "platformRadius" -> config.platformRadius;
            case "netherLavaDepth" -> config.netherLavaDepth;
            case "endKeepRadius" -> config.endKeepRadius;
            case "masonFrameCost" -> config.masonFrameCost;
            case "masonFrameCount" -> config.masonFrameCount;
            case "masonMaxTrades" -> config.masonMaxTrades;
            default -> 0;
        };
    }

    private static boolean boolValue(String key) {
        LfyBlockConfig.Data config = LfyBlockConfig.get();
        return switch (key) {
            case "endKeepIronBars" -> config.endKeepIronBars;
            case "masonTradeEnabled" -> config.masonTradeEnabled;
            default -> false;
        };
    }

    private static int reportSet(CommandContext<CommandSourceStack> context, String key, String value) {
        context.getSource().sendSuccess(() -> Component.literal("lfyblock." + key + " 已设置为 " + value), true);
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        LfyBlockConfig.Data config = LfyBlockConfig.get();
        String message = String.format(Locale.ROOT,
                "lfyblock 状态: platformRadius=%d | netherLavaDepth=%d | endKeepRadius=%d"
                        + " | endKeepIronBars=%s | masonTradeEnabled=%s | masonFrameCost=%d"
                        + " | masonFrameCount=%d | masonMaxTrades=%d",
                config.platformRadius, config.netherLavaDepth, config.endKeepRadius,
                config.endKeepIronBars, config.masonTradeEnabled, config.masonFrameCost,
                config.masonFrameCount, config.masonMaxTrades);
        context.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> context) {
        boolean ok = LfyBlockConfig.reload();
        if (ok) {
            context.getSource().sendSuccess(() -> Component.literal("lfyblock 配置已重新加载"), true);
            return 1;
        }
        context.getSource().sendFailure(Component.literal(
                "lfyblock 配置文件损坏，已备份为 config/lfyblock.json.broken，继续沿用当前配置，当前有效配置已写回 config/lfyblock.json"));
        return 0;
    }

    private static int verify(CommandContext<CommandSourceStack> context) {
        return WorldVerifier.verify(context.getSource()) ? 1 : 0;
    }

    private static int verifyPortal(CommandContext<CommandSourceStack> context) {
        return WorldVerifier.verifyPortal(context.getSource()) ? 1 : 0;
    }
}
