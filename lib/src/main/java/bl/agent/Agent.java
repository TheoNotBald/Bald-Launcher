package bl.agent;

import bl.AgentLog;

import java.lang.instrument.Instrumentation;

import bl.agent.hook.AttackHook;
import bl.agent.hook.BlockBreakingHook;
import bl.agent.hook.CameraUpdateHook;
import bl.agent.hook.ChatCommandHook;
import bl.agent.hook.CriticalAttackHook;
import bl.agent.hook.EyeHeightHook;
import bl.agent.hook.GameRenderHook;
import bl.agent.hook.GetBlockStateHook;
import bl.agent.hook.HitboxHook;
import bl.agent.hook.KeepAliveHook;
import bl.agent.hook.KeyboardHook;
import bl.agent.hook.LookDirectionHook;
import bl.agent.hook.OverlayMessageHook;
import bl.agent.hook.PacketHook;
import bl.agent.hook.PositionCorrectionHook;
import bl.agent.hook.ReceiveMotionHook;
import bl.agent.hook.ReceivePacketHook;
import bl.agent.hook.RenderLevelHook;
import bl.agent.hook.SendPositionHook;
import bl.agent.hook.SetScreenHook;
import bl.agent.hook.StuckHook;
import bl.agent.hook.SuggestionListHook;
import bl.agent.hook.TickHook;
import bl.agent.hook.TitleHook;
import bl.agent.hook.PlayerNameTagHook;
import bl.agent.hook.TimerHook;
import bl.agent.hook.UseItemHook;
import bl.agent.hook.UseItemOnHook;

public final class Agent {

    private Agent() {
    }

    public static void premain(String args, Instrumentation instrumentation) {
        AgentLog.info("[Bald Agent] premain loaded");
        GlfwProvisioner.provision();
        try {
            Patcher patcher = new Patcher();
            patcher.register(Descriptors.CLASS_MINECRAFT, new TickHook());
            patcher.register(Descriptors.CLASS_MINECRAFT, new BlockBreakingHook());
            patcher.register(Descriptors.CLASS_KEYBOARD_KEY_PRESS, new KeyboardHook());
            patcher.register(Descriptors.CLASS_MINECRAFT_SET_SCREEN, new SetScreenHook());
            patcher.register(Descriptors.CLASS_PLAYER_ATTACK, new AttackHook());
            patcher.register(Descriptors.CLASS_PLAYER_MAKE_STUCK, new StuckHook());
            patcher.register(Descriptors.CLASS_MULTIPLAYER_ATTACK, new CriticalAttackHook());
            patcher.register(Descriptors.CLASS_USE_ITEM_ON, new UseItemOnHook());
            // Same game-mode class; this one wraps useItem(Player, InteractionHand).
            patcher.register(Descriptors.CLASS_USE_ITEM_ON, new UseItemHook());
            patcher.register(Descriptors.CLASS_LISTENER_SEND, new PacketHook(true));
            patcher.register(Descriptors.CLASS_CONNECTION_SEND, new PacketHook(false));
            patcher.register(Descriptors.CLASS_CLIENT_SET_ENTITY_MOTION, new ReceiveMotionHook());
            patcher.register(Descriptors.CLASS_CLIENT_ANIMATE,
                    new ReceivePacketHook(Descriptors.CLIENT_ANIMATE));
            patcher.register(Descriptors.CLASS_PLAYER_POSITION_LOOK, new PositionCorrectionHook());
            patcher.register(Descriptors.CLASS_SEND_POSITION, new SendPositionHook());
            patcher.register(Descriptors.CLASS_RENDER_LEVEL, new RenderLevelHook());
            // PlayerEntityRenderer: hide the vanilla 3D tag while our fixed-size
            // overlay tag replaces it.
            patcher.register(new String[] {
                    "net/minecraft/client/render/entity/PlayerEntityRenderer",
                    "net/minecraft/class_1007" }, new PlayerNameTagHook());
            patcher.register(Descriptors.CLASS_CAMERA_UPDATE, new CameraUpdateHook());
            patcher.register(Descriptors.CLASS_ENTITY_CHANGE_LOOK, new LookDirectionHook());
            patcher.register(Descriptors.CLASS_GAME_RENDER, new GameRenderHook());
            patcher.register(Descriptors.CLASS_GET_BLOCK_STATE, new GetBlockStateHook());
            patcher.register(Descriptors.CLASS_LEVEL_GET_BLOCK_STATE, new GetBlockStateHook());
            patcher.register(Descriptors.CLASS_EYE_HEIGHT, new EyeHeightHook());
            patcher.register(Descriptors.CLASS_ENTITY_BOUNDING_BOX, new HitboxHook());
            patcher.register(Descriptors.CLASS_OVERLAY_MESSAGE, new OverlayMessageHook());
            patcher.register(Descriptors.CLASS_TITLE, new TitleHook());
            patcher.register(Descriptors.CLASS_SUBTITLE, new TitleHook());
            patcher.register(Descriptors.CLASS_CHAT_MESSAGE, new ChatCommandHook());
            patcher.register(Descriptors.CLASS_KEEP_ALIVE, new KeepAliveHook());
            patcher.register(Descriptors.CLASS_PING, new ReceivePacketHook(Descriptors.PING));
            patcher.register(Descriptors.CLASS_CUSTOM_PAYLOAD,
                    new ReceivePacketHook(Descriptors.CUSTOM_PAYLOAD));
            patcher.register(Descriptors.CLASS_COMMAND_SUGGESTIONS,
                    new ReceivePacketHook(Descriptors.COMMAND_SUGGESTIONS));
            patcher.register(Descriptors.CLASS_SUGGESTION_LIST_RENDER, new SuggestionListHook());
            patcher.register(Descriptors.CLASS_LOGIN, new ReceivePacketHook(Descriptors.LOGIN));
            patcher.register(Descriptors.CLASS_DELTA_TIMER, new TimerHook());
            instrumentation.addTransformer(patcher, true);
            AgentLog.info("[Bald Agent] Waiting for the game classloader before initializing modules");
        } catch (Throwable t) {
            AgentLog.error("[Bald Agent] Agent startup failed");
            AgentLog.printStackTrace(t);
        }
    }
}
