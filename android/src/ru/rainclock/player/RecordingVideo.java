package ru.rainclock.player;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLUtils;
import android.os.Build;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;

import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/** Owns a private EGL context on the recording worker. All times are relative to the audio clock. */
final class RecordingVideo {
    private static final String AVC = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final int WIDTH = 720, HEIGHT = 1280, FPS = 24;
    private final RecordingMux mux;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final FloatBuffer quad = ByteBuffer.allocateDirect(8 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
    private MediaCodec encoder;
    private Surface input;
    private EGLDisplay display = EGL_NO_DISPLAY;
    private EGLContext context = EGL_NO_CONTEXT;
    private EGLSurface window = EGL_NO_SURFACE;
    private long lastPts = -1;

    RecordingVideo(RecordingMux mux) throws Exception {
        this.mux = mux;
        boolean ready = false;
        try {
            int width = openEncoder();
            openGl(width, width * 16 / 9);
            ready = true;
        } finally {
            if (!ready) release();
        }
    }

    private int openEncoder() throws IOException {
        MediaCodecInfo[] codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        if (Build.VERSION.SDK_INT >= 29) {
            Arrays.sort(codecs, (a, b) -> Boolean.compare(b.isHardwareAccelerated(), a.isHardwareAccelerated()));
        }
        Exception last = null;
        // Preserve the portrait aspect ratio even on older encoders with 16-pixel alignment.
        for (int width : new int[]{WIDTH, 576, 432, 288}) {
            int height = width * 16 / 9;
            for (MediaCodecInfo codec : codecs) {
                if (!codec.isEncoder() || (Build.VERSION.SDK_INT >= 29 && codec.isAlias())) continue;
                boolean avc = false;
                for (String type : codec.getSupportedTypes()) if (AVC.equalsIgnoreCase(type)) avc = true;
                if (!avc) continue;
                try {
                    MediaCodecInfo.CodecCapabilities caps = codec.getCapabilitiesForType(AVC);
                    MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
                    if (!video.areSizeAndRateSupported(width, height, FPS)) continue;
                    boolean surface = false;
                    for (int color : caps.colorFormats)
                        if (color == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) surface = true;
                    if (!surface) continue;
                    MediaFormat format = MediaFormat.createVideoFormat(AVC, width, height);
                    format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                    format.setInteger(MediaFormat.KEY_BIT_RATE,
                            video.getBitrateRange().clamp((int)(4_000_000L * width / WIDTH)));
                    format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
                    format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                    if (Build.VERSION.SDK_INT >= 29) format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
                    if (caps.getEncoderCapabilities().isBitrateModeSupported(
                            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
                        format.setInteger(MediaFormat.KEY_BITRATE_MODE,
                                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
                    }
                    encoder = MediaCodec.createByCodecName(codec.getName());
                    encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    input = encoder.createInputSurface();
                    encoder.start();
                    return width;
                } catch (IOException | RuntimeException error) {
                    last = error;
                    closeEncoder();
                }
            }
        }
        throw new IOException("Не удалось запустить кодер H.264", last);
    }

    private void openGl(int width, int height) throws IOException {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        checkEgl(display != EGL_NO_DISPLAY && eglInitialize(display, version, 0, version, 1));
        int[] attributes = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
            EGLExt.EGL_RECORDABLE_ANDROID, EGL_TRUE, EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        checkEgl(eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0);
        context = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
                new int[]{EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE}, 0);
        checkEgl(context != EGL_NO_CONTEXT);
        window = eglCreateWindowSurface(display, configs[0], input, new int[]{EGL_NONE}, 0);
        checkEgl(window != EGL_NO_SURFACE);
        checkEgl(eglMakeCurrent(display, window, window, context));

        // Android bitmap row 0 is the top, while GL clip space starts at the bottom.
        int program = glCreateProgram();
        attach(program, GL_VERTEX_SHADER,
                "attribute vec2 pos; varying mediump vec2 uv;" +
                "void main(){ gl_Position=vec4(pos,0.,1.); uv=vec2(pos.x,-pos.y)*0.5+0.5; }");
        attach(program, GL_FRAGMENT_SHADER,
                "precision mediump float; uniform sampler2D frame; varying mediump vec2 uv;" +
                "void main(){ gl_FragColor=texture2D(frame,uv); }");
        glLinkProgram(program);
        int[] ok = new int[1];
        glGetProgramiv(program, GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IOException(glGetProgramInfoLog(program));
        glUseProgram(program);
        glViewport(0, 0, width, height);
        int pos = glGetAttribLocation(program, "pos");
        quad.put(new float[]{-1,-1, 1,-1, -1,1, 1,1});
        ((java.nio.Buffer)quad).position(0);
        glVertexAttribPointer(pos, 2, GL_FLOAT, false, 0, quad);
        glEnableVertexAttribArray(pos);
        int[] texture = new int[1];
        glGenTextures(1, texture, 0);
        glBindTexture(GL_TEXTURE_2D, texture[0]);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, WIDTH, HEIGHT, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);
        checkGl();
    }

    private static void attach(int program, int type, String source) throws IOException {
        int shader = glCreateShader(type);
        glShaderSource(shader, source);
        glCompileShader(shader);
        int[] ok = new int[1];
        glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IOException(glGetShaderInfoLog(shader));
        glAttachShader(program, shader);
        glDeleteShader(shader);
    }

    private static void checkEgl(boolean success) throws IOException {
        if (!success) throw new IOException("EGL 0x" + Integer.toHexString(eglGetError()));
    }

    private static void checkGl() throws IOException {
        int error = glGetError();
        if (error != GL_NO_ERROR) throw new IOException("GL 0x" + Integer.toHexString(error));
    }

    private void draw(Bitmap image) throws IOException {
        GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, image);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        checkGl();
    }

    void warmUp(Bitmap blank) throws IOException {
        // Do the first shader draw before the camera and audio timeline starts.
        // No buffer swap: the blank image never reaches the encoder.
        draw(blank);
        glFinish();
        checkGl();
    }

    void frame(Bitmap image, long ptsUs) throws Exception {
        // Drain before swapping so a full codec queue cannot stall the GL producer.
        drain(false);
        draw(image);
        lastPts = Math.max(lastPts + 1, ptsUs);
        checkEgl(EGLExt.eglPresentationTimeANDROID(display, window, lastPts * 1000L));
        checkEgl(eglSwapBuffers(display, window));
        drain(false);
    }

    void finish() throws Exception {
        encoder.signalEndOfInputStream();
        drain(true);
    }

    private void drain(boolean finishing) throws Exception {
        long deadline = finishing ? System.nanoTime() + 5_000_000_000L : 0;
        while (true) {
            int index = encoder.dequeueOutputBuffer(info, finishing ? 10_000 : 0);
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!finishing) return;
                if (System.nanoTime() >= deadline) throw new IOException("Кодер H.264 не завершил запись");
            } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                mux.format(false, encoder.getOutputFormat());
            } else if (index >= 0) {
                boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                try {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer data = encoder.getOutputBuffer(index);
                        if (data == null) throw new IOException("Нет данных кодера H.264");
                        ((java.nio.Buffer)data).position(info.offset);
                        ((java.nio.Buffer)data).limit(info.offset + info.size);
                        mux.sample(false, data, info);
                    }
                } finally {
                    encoder.releaseOutputBuffer(index, false);
                }
                if (end) return;
            }
        }
    }

    private void closeEncoder() {
        if (input != null) {
            input.release();
            input = null;
        }
        if (encoder != null) {
            try { encoder.stop(); } catch (RuntimeException ignored) {}
            try { encoder.release(); } catch (RuntimeException ignored) {}
            encoder = null;
        }
    }

    void release() {
        try {
            if (display != EGL_NO_DISPLAY) {
                eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                if (window != EGL_NO_SURFACE) eglDestroySurface(display, window);
                // No shared context: destroying it also frees the texture and shader objects.
                if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
                eglReleaseThread();
                eglTerminate(display);
                display = EGL_NO_DISPLAY;
            }
        } finally {
            closeEncoder();
        }
    }
}
