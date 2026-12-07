package com.pixeltv.client.input;

import com.pixeltv.tv.RemoteButton;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;
import org.lwjgl.system.MemoryStack;

import java.util.function.Consumer;

/**
 * Lets a game controller act as the TV remote:
 * D-pad / left stick = arrows, A = OK, B = Back, X = play/pause, Y = type,
 * Start = Home, LB/RB = -10s/+10s, LT/RT = volume, Back/Select = hide/show the YouTube player bar,
 * right stick click = captions, left stick click = show/hide the on-screen remote.
 */
public final class Gamepad {
    public interface Listener {
        void press(RemoteButton button);

        void type();

        void toggleRemote();
    }

    private static final int REPEAT_DELAY_MS = 380, REPEAT_RATE_MS = 110;
    private static final int UP = 0, DOWN = 1, LEFT = 2, RIGHT = 3, A = 4, B = 5, X = 6, Y = 7,
            START = 8, LB = 9, RB = 10, LT = 11, RT = 12, SELECT = 13, L3 = 14, R3 = 15, COUNT = 16;

    private final boolean[] down = new boolean[COUNT];
    private final long[] since = new long[COUNT];
    private final long[] lastFire = new long[COUNT];

    public void poll(Listener listener) {
        int jid = findGamepad();
        if (jid < 0) return;
        boolean[] now = new boolean[COUNT];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLFWGamepadState st = GLFWGamepadState.malloc(stack);
            if (!GLFW.glfwGetGamepadState(jid, st)) return;
            float lx = st.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_X), ly = st.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_Y);
            now[UP] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_UP) == GLFW.GLFW_PRESS || ly < -0.6f;
            now[DOWN] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_DOWN) == GLFW.GLFW_PRESS || ly > 0.6f;
            now[LEFT] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_LEFT) == GLFW.GLFW_PRESS || lx < -0.6f;
            now[RIGHT] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_RIGHT) == GLFW.GLFW_PRESS || lx > 0.6f;
            now[A] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_A) == GLFW.GLFW_PRESS;
            now[B] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_B) == GLFW.GLFW_PRESS;
            now[X] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_X) == GLFW.GLFW_PRESS;
            now[Y] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_Y) == GLFW.GLFW_PRESS;
            now[START] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_START) == GLFW.GLFW_PRESS;
            now[SELECT] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_BACK) == GLFW.GLFW_PRESS;
            now[L3] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_LEFT_THUMB) == GLFW.GLFW_PRESS;
            now[R3] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_THUMB) == GLFW.GLFW_PRESS;
            now[LB] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_LEFT_BUMPER) == GLFW.GLFW_PRESS;
            now[RB] = st.buttons(GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER) == GLFW.GLFW_PRESS;
            now[LT] = st.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_TRIGGER) > 0.5f;
            now[RT] = st.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER) > 0.5f;
        }
        long t = System.currentTimeMillis();
        for (int i = 0; i < COUNT; i++) {
            boolean fire = false;
            if (now[i] && !down[i]) {
                fire = true;
                since[i] = t;
                lastFire[i] = t;
            } else if (now[i] && repeats(i) && t - since[i] > REPEAT_DELAY_MS && t - lastFire[i] > REPEAT_RATE_MS) {
                fire = true;
                lastFire[i] = t;
            }
            down[i] = now[i];
            if (fire) dispatch(i, listener);
        }
    }

    private static boolean repeats(int i) {
        return i <= RIGHT || i == LT || i == RT || i == LB || i == RB;
    }

    private static void dispatch(int i, Listener l) {
        switch (i) {
            case UP -> l.press(RemoteButton.UP);
            case DOWN -> l.press(RemoteButton.DOWN);
            case LEFT -> l.press(RemoteButton.LEFT);
            case RIGHT -> l.press(RemoteButton.RIGHT);
            case A -> l.press(RemoteButton.OK);
            case B -> l.press(RemoteButton.BACK);
            case X -> l.press(RemoteButton.PLAY_PAUSE);
            case Y -> l.type();
            case START -> l.press(RemoteButton.HOME);
            case LB -> l.press(RemoteButton.REWIND);
            case RB -> l.press(RemoteButton.FAST_FORWARD);
            case LT -> l.press(RemoteButton.VOL_DOWN);
            case RT -> l.press(RemoteButton.VOL_UP);
            case SELECT -> l.press(RemoteButton.HIDE_UI);
            case R3 -> l.press(RemoteButton.CAPTIONS);
            case L3 -> l.toggleRemote();
            default -> { }
        }
    }

    private static int findGamepad() {
        for (int jid = GLFW.GLFW_JOYSTICK_1; jid <= GLFW.GLFW_JOYSTICK_LAST; jid++) {
            if (GLFW.glfwJoystickPresent(jid) && GLFW.glfwJoystickIsGamepad(jid)) return jid;
        }
        return -1;
    }
}
