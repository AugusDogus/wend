package dev.augie.wend;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * OpenGL ES 2.0 port of the NEAT animated gradient by FireCMS
 * (https://github.com/firecmsco/neat): a 50x80 plane tilted by -PI/3.5 under an
 * orthographic camera, displaced by Perlin waves, coloured by five simplex-noise
 * layers over a base colour, with height-based highlights/shadows and saturation.
 * What NEAT's default preset leaves off (grain, texture, flow distortion, fresnel
 * and the rest), the watermark and mouse handling are omitted.
 *
 * <p>Changed for Wend: the colours are a night's, navy, violet, magenta and cyan, the
 * brightest in the layers that cover least; it moves slower, beside a map; and its
 * waves are {@link #AMPLITUDE} high, not 3.75, so the plane never folds over itself.
 * NEAT's does in nearly every frame, a hard edge that shows as steps at Wend's quarter
 * size. Without folds it needs no depth buffer.
 *
 * <p>NEAT is used under its license, reproduced here:
 *
 * <pre>
 * The MIT License (MIT)
 *
 * Copyright (c) 2024-present FireCMS
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * ---
 *
 * The Commons Clause License Condition v1.0
 *
 * The Software is provided to you by the Licensor under the License, as defined
 * below, subject to the following condition.
 *
 * Without limiting other conditions in the License, the grant of rights under
 * the License will not include, and the License does not grant to you, the right
 * to Sell the Software.
 *
 * For purposes of the foregoing, "Sell" means practicing any or all of the
 * rights granted to you under the License to provide to third parties, for a fee
 * or other consideration (including without limitation fees for hosting or
 * consulting/ support services related to the Software), a product or service
 * whose value derives, entirely or substantially, from the functionality of the
 * Software. Any license notice or attribution required by the License must also
 * include this Commons Clause License Condition notice.
 *
 * Software: Neat Gradient
 * License: MIT
 * Licensor: FireCMS
 * </pre>
 *
 * <p>All methods run on the GL thread.
 */
final class NeatScene {
    // NEAT's PLANE_WIDTH and PLANE_HEIGHT.
    private static final double PLANE_WIDTH = 50;
    private static final double PLANE_HEIGHT = 80;
    // NEAT's speed 1 (its preset has 2.5), which it stores divided by 20.
    private static final double SPEED = 1.0 / 20;
    /**
     * The waves' height. Seen from the camera's tilt the plane folds over itself where they are
     * steeper than cot(PI / 3.5); NEAT's noise is at its steepest below that up to a height of 1.9.
     */
    private static final String AMPLITUDE = "1.75";
    /** The base colour, then NEAT's five layers over it, from the one that covers most to least. */
    private static final int[] COLORS = {0x49166E, 0x0A0838, 0x6A2FB0, 0x060420, 0xC9349F, 0x4FC4EE};
    // Mesh built in init(), sized for the head unit's 1280x720 buffer.
    private static final int INITIAL_WIDTH = 1280;
    private static final int INITIAL_HEIGHT = 720;

    // Shared by both shaders' noise; copied from NEAT's buildNoise().
    private static final String NOISE =
            "vec4 permute(vec4 x) {\n"
            + "    return floor(fract(sin(x) * 43758.5453123) * 289.0);\n"
            + "}\n"
            + "vec4 taylorInvSqrt(vec4 r) {\n"
            + "  return 1.79284291400159 - 0.85373472095314 * r;\n"
            + "}\n"
            + "vec3 fade(vec3 t) {\n"
            + "  return t*t*t*(t*(t*6.0-15.0)+10.0);\n"
            + "}\n"
            + "float snoise(vec3 v) {\n"
            + "  const vec2  C = vec2(1.0/6.0, 1.0/3.0) ;\n"
            + "  const vec4  D = vec4(0.0, 0.5, 1.0, 2.0);\n"
            + "  vec3 i  = floor(v + dot(v, C.yyy) );\n"
            + "  vec3 x0 =   v - i + dot(i, C.xxx) ;\n"
            + "  vec3 g = step(x0.yzx, x0.xyz);\n"
            + "  vec3 l = 1.0 - g;\n"
            + "  vec3 i1 = min( g.xyz, l.zxy );\n"
            + "  vec3 i2 = max( g.xyz, l.zxy );\n"
            + "  vec3 x1 = x0 - i1 + C.xxx;\n"
            + "  vec3 x2 = x0 - i2 + C.yyy;\n"
            + "  vec3 x3 = x0 - D.yyy;\n"
            + "  vec4 p = permute( permute( permute(\n"
            + "            i.z + vec4(0.0, i1.z, i2.z, 1.0 ))\n"
            + "          + i.y + vec4(0.0, i1.y, i2.y, 1.0 ))\n"
            + "          + i.x + vec4(0.0, i1.x, i2.x, 1.0 ));\n"
            + "  float n_ = 0.142857142857;\n"
            + "  vec3  ns = n_ * D.wyz - D.xzx;\n"
            + "  vec4 j = p - 49.0 * floor(p * ns.z * ns.z);\n"
            + "  vec4 x_ = floor(j * ns.z);\n"
            + "  vec4 y_ = floor(j - 7.0 * x_ );\n"
            + "  vec4 x = x_ *ns.x + ns.yyyy;\n"
            + "  vec4 y = y_ *ns.x + ns.yyyy;\n"
            + "  vec4 h = 1.0 - abs(x) - abs(y);\n"
            + "  vec4 b0 = vec4( x.xy, y.xy );\n"
            + "  vec4 b1 = vec4( x.zw, y.zw );\n"
            + "  vec4 s0 = floor(b0)*2.0 + 1.0;\n"
            + "  vec4 s1 = floor(b1)*2.0 + 1.0;\n"
            + "  vec4 sh = -step(h, vec4(0.0));\n"
            + "  vec4 a0 = b0.xzyw + s0.xzyw*sh.xxyy ;\n"
            + "  vec4 a1 = b1.xzyw + s1.xzyw*sh.zzww ;\n"
            + "  vec3 p0 = vec3(a0.xy,h.x);\n"
            + "  vec3 p1 = vec3(a0.zw,h.y);\n"
            + "  vec3 p2 = vec3(a1.xy,h.z);\n"
            + "  vec3 p3 = vec3(a1.zw,h.w);\n"
            + "  vec4 norm = taylorInvSqrt(vec4(dot(p0,p0), dot(p1,p1), dot(p2, p2), dot(p3,p3)));\n"
            + "  p0 *= norm.x;\n"
            + "  p1 *= norm.y;\n"
            + "  p2 *= norm.z;\n"
            + "  p3 *= norm.w;\n"
            + "  vec4 m = max(0.6 - vec4(dot(x0,x0), dot(x1,x1), dot(x2,x2), dot(x3,x3)), 0.0);\n"
            + "  m = m * m;\n"
            + "  return 42.0 * dot( m*m, vec4( dot(p0,x0), dot(p1,x1),\n"
            + "                                dot(p2,x2), dot(p3,x3) ) );\n"
            + "}\n"
            + "float cnoise(vec3 P) {\n"
            + "  vec3 Pi0 = floor(P);\n"
            + "  vec3 Pi1 = Pi0 + vec3(1.0);\n"
            + "  vec3 Pf0 = fract(P);\n"
            + "  vec3 Pf1 = Pf0 - vec3(1.0);\n"
            + "  vec4 ix = vec4(Pi0.x, Pi1.x, Pi0.x, Pi1.x);\n"
            + "  vec4 iy = vec4(Pi0.yy, Pi1.yy);\n"
            + "  vec4 iz0 = Pi0.zzzz;\n"
            + "  vec4 iz1 = Pi1.zzzz;\n"
            + "  vec4 ixy = permute(permute(ix) + iy);\n"
            + "  vec4 ixy0 = permute(ixy + iz0);\n"
            + "  vec4 ixy1 = permute(ixy + iz1);\n"
            + "  vec4 gx0 = ixy0 * (1.0 / 7.0);\n"
            + "  vec4 gy0 = fract(floor(gx0) * (1.0 / 7.0)) - 0.5;\n"
            + "  gx0 = fract(gx0);\n"
            + "  vec4 gz0 = vec4(0.5) - abs(gx0) - abs(gy0);\n"
            + "  vec4 sz0 = step(gz0, vec4(0.0));\n"
            + "  gx0 -= sz0 * (step(0.0, gx0) - 0.5);\n"
            + "  gy0 -= sz0 * (step(0.0, gy0) - 0.5);\n"
            + "  vec4 gx1 = ixy1 * (1.0 / 7.0);\n"
            + "  vec4 gy1 = fract(floor(gx1) * (1.0 / 7.0)) - 0.5;\n"
            + "  gx1 = fract(gx1);\n"
            + "  vec4 gz1 = vec4(0.5) - abs(gx1) - abs(gy1);\n"
            + "  vec4 sz1 = step(gz1, vec4(0.0));\n"
            + "  gx1 -= sz1 * (step(0.0, gx1) - 0.5);\n"
            + "  gy1 -= sz1 * (step(0.0, gy1) - 0.5);\n"
            + "  vec3 g000 = vec3(gx0.x,gy0.x,gz0.x);\n"
            + "  vec3 g100 = vec3(gx0.y,gy0.y,gz0.y);\n"
            + "  vec3 g010 = vec3(gx0.z,gy0.z,gz0.z);\n"
            + "  vec3 g110 = vec3(gx0.w,gy0.w,gz0.w);\n"
            + "  vec3 g001 = vec3(gx1.x,gy1.x,gz1.x);\n"
            + "  vec3 g101 = vec3(gx1.y,gy1.y,gz1.y);\n"
            + "  vec3 g011 = vec3(gx1.z,gy1.z,gz1.z);\n"
            + "  vec3 g111 = vec3(gx1.w,gy1.w,gz1.w);\n"
            + "  vec4 norm0 = taylorInvSqrt(vec4(dot(g000, g000), dot(g010, g010), dot(g100, g100), dot(g110, g110)));\n"
            + "  g000 *= norm0.x;\n"
            + "  g010 *= norm0.y;\n"
            + "  g100 *= norm0.z;\n"
            + "  g110 *= norm0.w;\n"
            + "  vec4 norm1 = taylorInvSqrt(vec4(dot(g001, g001), dot(g011, g011), dot(g101, g101), dot(g111, g111)));\n"
            + "  g001 *= norm1.x;\n"
            + "  g011 *= norm1.y;\n"
            + "  g101 *= norm1.z;\n"
            + "  g111 *= norm1.w;\n"
            + "  float n000 = dot(g000, Pf0);\n"
            + "  float n100 = dot(g100, vec3(Pf1.x, Pf0.yz));\n"
            + "  float n010 = dot(g010, vec3(Pf0.x, Pf1.y, Pf0.z));\n"
            + "  float n110 = dot(g110, vec3(Pf1.xy, Pf0.z));\n"
            + "  float n001 = dot(g001, vec3(Pf0.xy, Pf1.z));\n"
            + "  float n101 = dot(g101, vec3(Pf1.x, Pf0.y, Pf1.z));\n"
            + "  float n011 = dot(g011, vec3(Pf0.x, Pf1.yz));\n"
            + "  float n111 = dot(g111, Pf1);\n"
            + "  vec3 fade_xyz = fade(Pf0);\n"
            + "  vec4 n_z = mix(vec4(n000, n100, n010, n110), vec4(n001, n101, n011, n111), fade_xyz.z);\n"
            + "  vec2 n_yz = mix(n_z.xy, n_z.zw, fade_xyz.y);\n"
            + "  float n_xyz = mix(n_yz.x, n_yz.y, fade_xyz.x);\n"
            + "  return 2.2 * n_xyz;\n"
            + "}\n";

    // NEAT's vertex shader with the preset's flags and uniforms folded in:
    // flat shading, flow field a no-op (flowEase 0, flowDistortionA 0), yOffset 0,
    // wave frequency 0.08/0.12, pressure (0.75, 1.0), blending 0.8.
    private static final String VERTEX_SHADER =
            "precision highp float;\n"
            + "attribute vec4 a_vertex;\n" // plane x, y, then uv
            + "uniform mat4 u_mvp;\n"
            + "uniform float u_time;\n"
            + "varying vec3 v_color;\n"
            + "varying float v_displacement;\n"
            + NOISE
            + "vec3 layer(vec3 color, vec3 stop, float i, vec2 uv, float t) {\n"
            + "    float noiseFlow = (1. + i) / 30.;\n"
            + "    float noiseSpeed = (1. + i) * 0.11;\n"
            + "    float noiseSeed = 13. + i * 7.;\n"
            + "    float noise = snoise(vec3(uv.x * 0.5625 + t * noiseFlow * 2., uv.y, t * noiseSpeed) + noiseSeed)\n"
            + "        - (.1 * i) + (.5 * 0.8);\n"
            + "    noise = clamp(noise, 0.0, 0.9 + i * 0.02);\n"
            + "    return mix(color, stop, smoothstep(0.0, 0.8, noise));\n"
            + "}\n"
            + "void main() {\n"
            + "    float t = u_time;\n"
            + "    vec2 position = a_vertex.xy;\n"
            + "    vec2 uv = a_vertex.zw;\n"
            + "    float displacement = cnoise(vec3(0.08 * position.x + t, 0.12 * position.y + t, t));\n"
            + "    vec3 color = " + color(0) + ";\n"
            + "    color = layer(color, " + color(1) + ", 1.0, uv, t);\n"
            + "    color = layer(color, " + color(2) + ", 2.0, uv, t);\n"
            + "    color = layer(color, " + color(3) + ", 3.0, uv, t);\n"
            + "    color = layer(color, " + color(4) + ", 4.0, uv, t);\n"
            + "    color = layer(color, " + color(5) + ", 5.0, uv, t);\n"
            + "    v_color = color;\n"
            + "    v_displacement = displacement;\n"
            + "    gl_Position = u_mvp * vec4(position, displacement * " + AMPLITUDE + ", 1.0);\n" // normal is +z
            + "}\n";

    // NEAT's flat-shading path: highlights 0.05, shadows 0.01, saturation 1.2,
    // brightness 1. Alpha is 1, so NEAT's alpha blend is a no-op and is left off.
    private static final String FRAGMENT_SHADER =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
            + "precision highp float;\n"
            + "#else\n"
            + "precision mediump float;\n"
            + "#endif\n"
            + "varying vec3 v_color;\n"
            + "varying float v_displacement;\n"
            + "void main() {\n"
            + "    vec3 color = v_color + v_displacement * 0.05;\n"
            + "    float heightShadow = 1.0 - v_displacement;\n"
            + "    color -= heightShadow * heightShadow * 0.01;\n"
            + "    color = mix(vec3(dot(color, vec3(0.2125, 0.7154, 0.0721))), color, 1.2);\n"
            + "    gl_FragColor = vec4(color, 1.0);\n"
            + "}\n";

    private int program;
    private int vertexBuffer;
    private int indexBuffer;
    private int timeLocation = -1;
    private int mvpLocation = -1;
    private int segments;
    private int indexCount;
    private int matrixWidth;
    private int matrixHeight;
    private final float[] mvp = new float[16];

    void init() {
        int vertex = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fragment;
        try {
            fragment = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        } catch (IllegalStateException e) {
            GLES20.glDeleteShader(vertex);
            throw e;
        }
        int linked = GLES20.glCreateProgram();
        GLES20.glAttachShader(linked, vertex);
        GLES20.glAttachShader(linked, fragment);
        GLES20.glBindAttribLocation(linked, 0, "a_vertex");
        GLES20.glLinkProgram(linked);
        GLES20.glDeleteShader(vertex);
        GLES20.glDeleteShader(fragment);
        int[] status = new int[1];
        GLES20.glGetProgramiv(linked, GLES20.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(linked);
            GLES20.glDeleteProgram(linked);
            throw new IllegalStateException("NeatScene program failed to link: " + log);
        }
        program = linked;
        timeLocation = GLES20.glGetUniformLocation(program, "u_time");
        mvpLocation = GLES20.glGetUniformLocation(program, "u_mvp");

        int[] buffers = new int[2];
        GLES20.glGenBuffers(2, buffers, 0);
        vertexBuffer = buffers[0];
        indexBuffer = buffers[1];
        segments = 0;
        matrixWidth = 0;
        matrixHeight = 0;
        uploadMesh(segmentsFor(INITIAL_WIDTH, INITIAL_HEIGHT));
    }

    /**
     * Draws into a buffer {@code bufferWidth} by {@code bufferHeight} what NEAT shows on a canvas
     * {@code canvasWidth} by {@code canvasHeight}: its camera and mesh follow the canvas's size, so
     * a smaller buffer shows the same picture, only coarser.
     */
    void draw(int bufferWidth, int bufferHeight, int canvasWidth, int canvasHeight, float seconds) {
        if (program == 0) {
            throw new IllegalStateException("NeatScene.draw called before init() or after release()");
        }
        int w = Math.max(1, canvasWidth);
        int h = Math.max(1, canvasHeight);
        int wanted = segmentsFor(w, h);
        if (wanted != segments) uploadMesh(wanted);
        if (w != matrixWidth || h != matrixHeight) {
            updateMatrix(w, h);
            matrixWidth = w;
            matrixHeight = h;
        }

        GLES20.glViewport(0, 0, Math.max(1, bufferWidth), Math.max(1, bufferHeight));
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);

        GLES20.glUseProgram(program);
        // NEAT advances its clock by real seconds times speed.
        GLES20.glUniform1f(timeLocation, (float) (seconds * SPEED));
        GLES20.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vertexBuffer);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0);
        GLES20.glDisableVertexAttribArray(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    void release() {
        if (program != 0) GLES20.glDeleteProgram(program);
        if (vertexBuffer != 0 || indexBuffer != 0) {
            GLES20.glDeleteBuffers(2, new int[]{vertexBuffer, indexBuffer}, 0);
        }
        program = 0;
        vertexBuffer = 0;
        indexBuffer = 0;
        segments = 0;
        indexCount = 0;
    }

    /**
     * About one segment per 24 px of the canvas, 24 to 240: a quarter of NEAT's each way, as Wend
     * draws at a quarter of the size, so a sixteenth of its noise to work out each frame.
     */
    static int segmentsFor(int width, int height) {
        int longest = Math.max(width, height);
        return (int) Math.min(240, Math.max(24, Math.round(longest / 24.0)));
    }

    private static String color(int layer) {
        int rgb = COLORS[layer];
        return "vec3(" + (rgb >> 16) + ".0, " + (rgb >> 8 & 0xFF) + ".0, " + (rgb & 0xFF) + ".0) / 255.0";
    }

    private static int compile(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(shader);
            GLES20.glDeleteShader(shader);
            String stage = type == GLES20.GL_VERTEX_SHADER ? "vertex" : "fragment";
            throw new IllegalStateException("NeatScene " + stage + " shader failed to compile: " + log);
        }
        return shader;
    }

    /** NEAT's generatePlaneGeometry(50, 80, n, n), as interleaved x, y, u, v (z and the +z normal are implicit). */
    private void uploadMesh(int n) {
        int columns = n + 1;
        int vertexCount = columns * columns; // At most 241^2, within 16-bit indices.
        FloatBuffer vertices = ByteBuffer.allocateDirect(vertexCount * 4 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        double segmentWidth = PLANE_WIDTH / n;
        double segmentHeight = PLANE_HEIGHT / n;
        for (int iy = 0; iy < columns; iy++) {
            double y = iy * segmentHeight - PLANE_HEIGHT / 2;
            for (int ix = 0; ix < columns; ix++) {
                double x = ix * segmentWidth - PLANE_WIDTH / 2;
                vertices.put((float) x).put((float) -y)
                        .put((float) ((double) ix / n)).put((float) (1 - (double) iy / n));
            }
        }
        vertices.position(0);

        int count = n * n * 6;
        ShortBuffer indices = ByteBuffer.allocateDirect(count * 2)
                .order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int iy = 0; iy < n; iy++) {
            for (int ix = 0; ix < n; ix++) {
                int a = ix + columns * iy;
                int b = ix + columns * (iy + 1);
                int c = (ix + 1) + columns * (iy + 1);
                int d = (ix + 1) + columns * iy;
                indices.put((short) a).put((short) b).put((short) d)
                        .put((short) b).put((short) c).put((short) d);
            }
        }
        indices.position(0);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vertexBuffer);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertexCount * 4 * 4, vertices, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, count * 2, indices, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        segments = n;
        indexCount = count;
    }

    /**
     * NEAT's updateCamera for a plane (zoom 1, near -100, far 1000) times its
     * model-view: translate(0, 0, -6) then rotateX(-PI / 3.5). Column-major.
     */
    private void updateMatrix(int width, int height) {
        double ratio = (double) width / height;
        double targetPlaneArea = (double) width * height / 1000000 * PLANE_WIDTH * PLANE_HEIGHT / 1.5;
        double targetWidth = Math.sqrt(targetPlaneArea * ratio);
        double targetHeight = targetPlaneArea / targetWidth;
        double left = -PLANE_WIDTH / 2;
        double right = Math.min((left + targetWidth) / 1.5, PLANE_WIDTH / 2);
        double top = PLANE_HEIGHT / 4;
        double bottom = Math.max((top - targetHeight) / 2, -PLANE_HEIGHT / 4);
        if (ratio < 1) {
            left *= ratio * 1.05;
            right *= ratio * 1.05;
            top *= 1.05;
            bottom *= 1.05;
        }
        double near = -100;
        double far = 1000;

        double sx = 2 / (right - left);
        double sy = 2 / (top - bottom);
        double sz = -2 / (far - near);
        double tx = -(right + left) / (right - left);
        double ty = -(top + bottom) / (top - bottom);
        double tz = -(far + near) / (far - near);
        double angle = -Math.PI / 3.5;
        double c = Math.cos(angle);
        double s = Math.sin(angle);

        // Projection * (columns (1,0,0,0), (0,c,s,0), (0,-s,c,0), (0,0,-6,1)).
        mvp[0] = (float) sx;
        mvp[1] = 0f;
        mvp[2] = 0f;
        mvp[3] = 0f;
        mvp[4] = 0f;
        mvp[5] = (float) (sy * c);
        mvp[6] = (float) (sz * s);
        mvp[7] = 0f;
        mvp[8] = 0f;
        mvp[9] = (float) (-sy * s);
        mvp[10] = (float) (sz * c);
        mvp[11] = 0f;
        mvp[12] = (float) tx;
        mvp[13] = (float) ty;
        mvp[14] = (float) (sz * -6 + tz);
        mvp[15] = 1f;
    }
}
