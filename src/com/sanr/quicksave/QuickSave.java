package com.sanr.quicksave;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.lang.reflect.Field;

/**
 * QuickSave —— 给集成服务器（单人 / 对局域网开放）补上 /save 系列命令。
 *
 * 原版把 /save-all、/save-off、/save-on 标记为「仅专用服务端」，
 * 集成服务器里这三条命令根本没有注册。
 *
 * 关于自动保存：26.2 的机制是 MinecraftServer.ticksUntilAutosave 逐 tick 递减，
 * 归零时触发 autoSave() 并重置倒计时。
 *
 * 注意：不能用 setAutoSave(boolean) —— 那是设置 ServerLevel.noSave（禁止写盘），
 * 用了会导致存档完全不落盘，手动保存和退出保存都会失效。
 * 这里直接操作 ticksUntilAutosave 字段，把它顶到 Integer.MAX_VALUE，
 * 倒计时永远到不了 0（约 3.4 年），等同于关闭自动保存，且不影响手动保存。
 */
public class QuickSave implements ModInitializer {

    private static final String FIELD_NAME = "ticksUntilAutosave";
    private static final int DISABLED = Integer.MAX_VALUE;
    private static final int NORMAL = 6000;          // 原版默认：5 分钟
    private static final int READ_ERROR = Integer.MIN_VALUE;
    private static final int DISABLED_THRESHOLD = 100_000;

    private static Field autosaveField;
    private static boolean fieldResolved;

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(Commands.literal("save")
                .requires(src -> Commands.LEVEL_GAMEMASTERS.check(src.permissions()))
                .executes(ctx -> {
                    ctx.getSource().getServer().saveEverything(true, true, true);
                    ctx.getSource().sendSuccess(
                        () -> Component.literal("§a✔ 世界已保存"), false);
                    return 1;
                })
                .then(Commands.literal("auto")
                    .then(Commands.literal("off").executes(ctx -> {
                        boolean ok = setTicks(ctx.getSource().getServer(), DISABLED);
                        ctx.getSource().sendSuccess(
                            () -> Component.literal(ok
                                ? "§c✖ 自动保存已关闭，5 分钟那次不会再触发"
                                : "§4✖ 失败：读不到 ticksUntilAutosave 字段"), false);
                        return ok ? 1 : 0;
                    }))
                    .then(Commands.literal("on").executes(ctx -> {
                        boolean ok = setTicks(ctx.getSource().getServer(), NORMAL);
                        ctx.getSource().sendSuccess(
                            () -> Component.literal(ok
                                ? "§a✔ 自动保存已恢复，5 分钟一次"
                                : "§4✖ 失败：读不到 ticksUntilAutosave 字段"), false);
                        return ok ? 1 : 0;
                    }))
                )
                .then(Commands.literal("status").executes(ctx -> {
                    int t = getTicks(ctx.getSource().getServer());
                    String desc;
                    if (t == READ_ERROR) {
                        desc = "§4状态未知（字段读取失败）";
                    } else if (t > DISABLED_THRESHOLD) {
                        desc = "§c已关闭§7（倒计时 " + (t / 20 / 60) + " 分钟后才归零）";
                    } else {
                        desc = "§a开启§7（" + (t / 20) + " 秒后保存）";
                    }
                    ctx.getSource().sendSuccess(
                        () -> Component.literal("§e自动保存: " + desc), false);
                    return 1;
                }))
            )
        );
    }

    private static Field resolveField() {
        if (!fieldResolved) {
            fieldResolved = true;
            try {
                Field f = MinecraftServer.class.getDeclaredField(FIELD_NAME);
                f.setAccessible(true);
                autosaveField = f;
            } catch (Throwable t) {
                autosaveField = null;
            }
        }
        return autosaveField;
    }

    private static boolean setTicks(MinecraftServer server, int value) {
        Field f = resolveField();
        if (f == null) return false;
        try {
            f.setInt(server, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int getTicks(MinecraftServer server) {
        Field f = resolveField();
        if (f == null) return READ_ERROR;
        try {
            return f.getInt(server);
        } catch (Throwable t) {
            return READ_ERROR;
        }
    }
}
