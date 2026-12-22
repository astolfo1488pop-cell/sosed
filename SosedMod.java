package ru.sosed;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

/** Первая версия: двери, шаги за спиной и силуэт вдалеке. */
public class SosedMod implements ModInitializer {
    // Паузы между событиями в тиках (20 тиков = 1 секунда). Меняй под себя.
    private static final int MIN_PAUSE = 20 * 120;
    private static final int MAX_PAUSE = 20 * 360;
    private static final String TAG = "sosed_figure";

    private final Random random = new Random();
    private int pause = MIN_PAUSE;

    // Тестовое событие по команде
    private String testEvent;
    private int testDelay;

    // Шаги
    private int stepsLeft;
    private int stepTimer;

    // Силуэт
    private Vec3 figure;
    private ServerLevel figureLevel;
    private int figureAge;
    private int watched;

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::tick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> {
            var root = Commands.literal("sosed");
            for (String name : new String[] {"door", "steps", "figure"}) {
                root.then(Commands.literal(name).executes(context -> {
                    testEvent = name;
                    testDelay = 60;
                    return 1;
                }));
            }
            dispatcher.register(root);
        });
    }

    private void tick(MinecraftServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            // Вышли из мира: сбрасываем всё
            figure = null;
            stepsLeft = 0;
            testEvent = null;
            pause = MIN_PAUSE;
            return;
        }
        ServerPlayer player = players.get(0);
        if (player.isSpectator()) return;

        tickSteps(server, player);
        tickFigure(server, player);

        if (testEvent != null && --testDelay <= 0) {
            run(testEvent, server, player);
            testEvent = null;
        }

        if (--pause <= 0) {
            String[] events = {"door", "steps", "figure"};
            boolean happened = run(events[random.nextInt(events.length)], server, player);
            // Если не вышло (нет двери или места), пробуем снова через 10 секунд
            pause = happened ? MIN_PAUSE + random.nextInt(MAX_PAUSE - MIN_PAUSE) : 200;
        }
    }

    private boolean run(String event, MinecraftServer server, ServerPlayer player) {
        return switch (event) {
            case "door" -> openDoor(player);
            case "steps" -> startSteps();
            default -> showFigure(server, player);
        };
    }

    private void command(MinecraftServer server, ServerLevel level, String text) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withSuppressedOutput(), text);
    }

    // Насколько прямо игрок смотрит на точку: 1 прямо, -1 спиной
    private double lookingAt(ServerPlayer player, Vec3 point) {
        Vec3 eyes = new Vec3(player.getX(), player.getEyeY(), player.getZ());
        return player.getLookAngle().dot(point.subtract(eyes).normalize());
    }

    private boolean openDoor(ServerPlayer player) {
        ServerLevel level = player.level();
        BlockPos center = player.blockPosition();
        List<BlockPos> doors = new ArrayList<>();
        for (int x = -10; x <= 10; x++) {
            for (int y = -3; y <= 3; y++) {
                for (int z = -10; z <= 10; z++) {
                    BlockPos pos = center.offset(x, y, z);
                    BlockState state = level.getBlockState(pos);
                    if (state.getBlock() instanceof DoorBlock
                            && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                            && !state.getValue(DoorBlock.OPEN)
                            && lookingAt(player, Vec3.atCenterOf(pos)) < 0.3) {
                        doors.add(pos);
                    }
                }
            }
        }
        if (doors.isEmpty()) return false;
        BlockPos pos = doors.get(random.nextInt(doors.size()));
        BlockState state = level.getBlockState(pos);
        ((DoorBlock) state.getBlock()).setOpen(null, level, state, pos, true);
        return true;
    }

    private boolean startSteps() {
        stepsLeft = 4 + random.nextInt(4);
        stepTimer = 0;
        return true;
    }

    private void tickSteps(MinecraftServer server, ServerPlayer player) {
        if (stepsLeft <= 0 || --stepTimer > 0) return;
        Vec3 look = player.getLookAngle();
        Vec3 back = new Vec3(-look.x, 0, -look.z).normalize();
        // Каждый шаг чуть ближе к спине
        double distance = 2.0 + stepsLeft * 0.7;
        command(server, player.level(), String.format(Locale.ROOT,
                "playsound minecraft:block.wood.step master @a %.2f %.2f %.2f 1 0.8",
                player.getX() + back.x * distance, player.getY(), player.getZ() + back.z * distance));
        stepsLeft--;
        stepTimer = 9;
    }

    private boolean showFigure(MinecraftServer server, ServerPlayer player) {
        if (figure != null) return false;
        ServerLevel level = player.level();
        Vec3 look = player.getLookAngle();
        double facing = Math.atan2(look.z, look.x);
        for (int attempt = 0; attempt < 40; attempt++) {
            // Сбоку, на краю зрения
            double side = random.nextBoolean() ? 1 : -1;
            double angle = facing + side * Math.toRadians(35 + random.nextInt(40));
            double distance = 20 + random.nextInt(14);
            int x = (int) Math.floor(player.getX() + Math.cos(angle) * distance);
            int z = (int) Math.floor(player.getZ() + Math.sin(angle) * distance);
            for (int dy = 6; dy >= -6; dy--) {
                BlockPos pos = new BlockPos(x, player.blockPosition().getY() + dy, z);
                if (!level.getBlockState(pos).isAir()
                        || !level.getBlockState(pos.above()).isAir()
                        || level.getBlockState(pos.below()).isAir()
                        || !level.getFluidState(pos.below()).isEmpty()) continue;
                Vec3 head = new Vec3(x + 0.5, pos.getY() + 1.6, z + 0.5);
                if (!visible(player, head)) continue;

                float yaw = (float) Math.toDegrees(
                        Math.atan2(-(player.getX() - head.x), player.getZ() - head.z));
                command(server, level, String.format(Locale.ROOT,
                        "summon minecraft:mannequin %.2f %d %.2f {Tags:[\"%s\"],Rotation:[%.1ff,0f],"
                                + "immovable:1b,Invulnerable:1b,Silent:1b,hide_description:1b,profile:{name:\"%s\"}}",
                        head.x, pos.getY(), head.z, TAG, yaw, player.getName().getString()));
                figure = head;
                figureLevel = level;
                figureAge = 0;
                watched = 0;
                return true;
            }
        }
        return false;
    }

    private boolean visible(ServerPlayer player, Vec3 target) {
        Vec3 eyes = new Vec3(player.getX(), player.getEyeY(), player.getZ());
        Vec3 line = target.subtract(eyes);
        int steps = (int) (line.length() * 2);
        for (int i = 1; i < steps; i++) {
            Vec3 point = eyes.add(line.scale((double) i / steps));
            BlockState state = player.level().getBlockState(BlockPos.containing(point));
            if (!state.isAir() && !state.canBeReplaced()) return false;
        }
        return true;
    }

    private void tickFigure(MinecraftServer server, ServerPlayer player) {
        if (figure == null) {
            // Убираем силуэт, оставшийся после выхода из мира
            if (server.getTickCount() % 100 == 0) removeFigure(server, player.level());
            return;
        }
        figureAge++;
        if (lookingAt(player, figure) > 0.97) watched++;
        double dx = player.getX() - figure.x;
        double dz = player.getZ() - figure.z;
        boolean close = dx * dx + dz * dz < 14 * 14;
        if (close || watched > 30 || figureAge > 600 || player.level() != figureLevel) {
            removeFigure(server, figureLevel);
            figure = null;
        }
    }

    private void removeFigure(MinecraftServer server, ServerLevel level) {
        String target = "@e[type=minecraft:mannequin,tag=" + TAG + "]";
        // Сначала уносим под мир, чтобы не было видно анимации смерти
        command(server, level, "tp " + target + " 0 -1000 0");
        command(server, level, "kill " + target);
    }
}
