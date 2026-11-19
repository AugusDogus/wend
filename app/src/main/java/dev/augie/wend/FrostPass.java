package dev.augie.wend;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Frosted glass under Wend's cards, drawn by the GPU with the background: the frame goes into a
 * texture, a quarter of it into a smaller one (box-filtered), and the frame on screen takes the
 * small one, softened again by a tent of taps, wherever the mask says a card is. The mask is the
 * cards' own continuous-corner shapes, drawn once when they change. Nothing is read back and the
 * cards draw only their tint, so frosting costs no main-thread work a frame. OpenGL ES 2.0.
 */
final class FrostPass {
    /** How much smaller than the frame the blurred copy is, on each side. */
    static final int SHRINK = 4;

    private int frameTexture, frameBuffer, smallTexture, smallBuffer, maskTexture;
    private int width, height, smallWidth, smallHeight;
    private int downProgram, downPosition, downTexel;
    private int mixProgram, mixPosition, mixTexel;
    private FloatBuffer quad;
    private Bitmap pendingMask;
    private boolean hasMask;

    void init() {
        downProgram = link(VERTEX, DOWN);
        downPosition = GLES20.glGetAttribLocation(downProgram, "a_position");
        downTexel = GLES20.glGetUniformLocation(downProgram, "u_texel");
        mixProgram = link(VERTEX, MIX);
        mixPosition = GLES20.glGetAttribLocation(mixProgram, "a_position");
        mixTexel = GLES20.glGetUniformLocation(mixProgram, "u_texel");
        GLES20.glUseProgram(mixProgram);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(mixProgram, "u_frame"), 0);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(mixProgram, "u_small"), 1);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(mixProgram, "u_mask"), 2);
        int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        maskTexture = names[0];
        quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
    }

    /** The cards' shapes, white where frosted, the frame's size; null for none. Taken on the next frame. */
    void mask(Bitmap alpha) {
        pendingMask = alpha;
        if (alpha == null) hasMask = false;
    }

    /** Whether any card is frosted, so {@link #begin} and {@link #finish} must wrap the frame. */
    boolean active() { return hasMask || pendingMask != null; }

    /** The frame that follows draws into a texture, {@code w} by {@code h}. */
    void begin(int w, int h) {
        if (w != width || h != height) resize(w, h);
        if (pendingMask != null) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexture);
            linear();
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, pendingMask, 0);
            pendingMask = null;
            hasMask = true;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer);
    }

    /** Blurs the frame and draws it to the screen, frosted under the mask. */
    void finish() {
        GLES20.glDisable(GLES20.GL_BLEND);
        // A box filter of four taps, each between four pixels, so the copy averages 16 of them.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, smallBuffer);
        GLES20.glViewport(0, 0, smallWidth, smallHeight);
        GLES20.glUseProgram(downProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexture);
        GLES20.glUniform2f(downTexel, 1f / width, 1f / height);
        quad(downPosition);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glUseProgram(mixProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, frameTexture);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, smallTexture);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexture);
        GLES20.glUniform2f(mixTexel, 1f / smallWidth, 1f / smallHeight);
        quad(mixPosition);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }

    void release() {
        GLES20.glDeleteTextures(3, new int[]{frameTexture, smallTexture, maskTexture}, 0);
        GLES20.glDeleteFramebuffers(2, new int[]{frameBuffer, smallBuffer}, 0);
        if (downProgram != 0) GLES20.glDeleteProgram(downProgram);
        if (mixProgram != 0) GLES20.glDeleteProgram(mixProgram);
        downProgram = mixProgram = 0;
    }

    private void resize(int w, int h) {
        if (frameTexture != 0) {
            GLES20.glDeleteTextures(2, new int[]{frameTexture, smallTexture}, 0);
            GLES20.glDeleteFramebuffers(2, new int[]{frameBuffer, smallBuffer}, 0);
        }
        width = w;
        height = h;
        smallWidth = Math.max(1, w / SHRINK);
        smallHeight = Math.max(1, h / SHRINK);
        int[] made = target(w, h);
        frameTexture = made[0];
        frameBuffer = made[1];
        made = target(smallWidth, smallHeight);
        smallTexture = made[0];
        smallBuffer = made[1];
    }

    /** @return a texture of {@code w} by {@code h} and a framebuffer drawing into it */
    private static int[] target(int w, int h) {
        int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        int texture = names[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        linear();
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glGenFramebuffers(1, names, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, names[0]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texture, 0);
        int status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Frost framebuffer " + w + "x" + h + " incomplete: 0x" + Integer.toHexString(status));
        }
        return new int[]{texture, names[0]};
    }

    private static void linear() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }

    private void quad(int position) {
        GLES20.glEnableVertexAttribArray(position);
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(position);
    }

    private static int link(String vertex, String fragment) {
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, vertex));
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, fragment));
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Frost program: " + GLES20.glGetProgramInfoLog(program));
        return program;
    }

    private static int compile(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Frost shader: " + GLES20.glGetShaderInfoLog(shader));
        return shader;
    }

    /** Framebuffer textures and the mask keep OpenGL's rows (bottom up) and the screen's, matching. */
    private static final String VERTEX = "attribute vec2 a_position;\nvarying vec2 v_uv;\n"
            + "void main() { v_uv = a_position * .5 + .5; gl_Position = vec4(a_position, 0., 1.); }\n";

    private static final String DOWN = "precision mediump float;\nuniform sampler2D u_frame;\nuniform vec2 u_texel;\n"
            + "varying vec2 v_uv;\n"
            + "void main() { vec2 d = u_texel;\n"
            + "  gl_FragColor = .25 * (texture2D(u_frame, v_uv + vec2(-d.x, -d.y)) + texture2D(u_frame, v_uv + vec2(d.x, -d.y))\n"
            + "    + texture2D(u_frame, v_uv + vec2(-d.x, d.y)) + texture2D(u_frame, v_uv + vec2(d.x, d.y))); }\n";

    /** The mask's rows run down, as the bitmap's do; the frame's run up. */
    private static final String MIX = "precision mediump float;\n"
            + "uniform sampler2D u_frame;\nuniform sampler2D u_small;\nuniform sampler2D u_mask;\nuniform vec2 u_texel;\n"
            + "varying vec2 v_uv;\n"
            + "void main() {\n"
            + "  vec3 sharp = texture2D(u_frame, v_uv).rgb;\n"
            + "  float m = texture2D(u_mask, vec2(v_uv.x, 1. - v_uv.y)).a;\n"
            + "  if (m <= 0.) { gl_FragColor = vec4(sharp, 1.); return; }\n"
            // A tent of nine taps over the small copy, a texel and a half apart, smooths its steps.
            + "  vec2 d = u_texel * 1.5; vec3 b = 4. * texture2D(u_small, v_uv).rgb;\n"
            + "  b += 2. * (texture2D(u_small, v_uv + vec2(d.x, 0.)).rgb + texture2D(u_small, v_uv - vec2(d.x, 0.)).rgb\n"
            + "    + texture2D(u_small, v_uv + vec2(0., d.y)).rgb + texture2D(u_small, v_uv - vec2(0., d.y)).rgb);\n"
            + "  b += texture2D(u_small, v_uv + d).rgb + texture2D(u_small, v_uv - d).rgb\n"
            + "    + texture2D(u_small, v_uv + vec2(d.x, -d.y)).rgb + texture2D(u_small, v_uv + vec2(-d.x, d.y)).rgb;\n"
            + "  float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(.06711056, .00583715))));\n"
            + "  gl_FragColor = vec4(mix(sharp, b / 16., m) + (noise - .5) / 255., 1.);\n"
            + "}\n";
}
