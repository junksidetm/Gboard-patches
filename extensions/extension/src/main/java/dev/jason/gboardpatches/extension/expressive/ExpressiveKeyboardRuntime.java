package dev.jason.gboardpatches.extension.expressive;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.inputmethodservice.InputMethodService;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import dev.jason.gboardpatches.extension.flagsettings.GboardFlagRuntimeContext;

/** Live Gboard runtime applying Expressive Keyboard styles, shapes, shaders, video/photo backdrops, audio/haptics, and JS mods. */
public final class ExpressiveKeyboardRuntime {
    private static final String TAG = "ExpressiveRuntime";
    private static final String KEYBOARD_ROOT_TAG = ".keyboard-base-area.keyboard-outline";
    private static final String FLOATING_KEYBOARD_ROOT_TAG = ".keyboard-base-area";
    private static final int OVERLAY_VIEW_ID = 0x7f0b7772;
    private static final int GL_VIEW_ID = 0x7f0b7773;
    private static final int VIDEO_VIEW_ID = 0x7f0b7774;
    private static final int TAG_ORIG_BG = 0x7f0b7775;
    private static final int TAG_TOUCH_HOOKED = 0x7f0b7776;
    private static final int TAG_KEY_STYLE_REF = 0x7f0b7777;

    private static final String WAVE_AGSL =
            "uniform shader content;\n"
            + "uniform float iTime;\n"
            + "uniform float power;\n"
            + "half4 main(float2 p) {\n"
            + "  p.x += sin(p.y * 0.035 + iTime * 2.5) * power;\n"
            + "  return content.eval(p);\n"
            + "}\n";

    private static final Map<Window, WindowState> STATES = new WeakHashMap<>();
    private static volatile WeakReference<InputMethodService> activeService =
            new WeakReference<>(null);
    private static volatile ExpressiveConfig.Snapshot cachedSnapshot;
    private static volatile long snapshotLoadedAtMs;
    private static volatile Bitmap cachedPhotoBitmap;
    private static volatile String cachedPhotoPath = "";
    private static volatile Bitmap cachedBackdropSample;

    private static final class WindowState {
        WeakReference<View> rootRef = new WeakReference<>(null);
        Drawable originalRootBg;
        Drawable originalWindowBg;
        boolean applied;
        SensorManager sensorManager;
        SensorEventListener tiltListener;
    }

    private ExpressiveKeyboardRuntime() {
    }

    public static boolean isEnabled() {
        return ExpressiveSettings.isEnabledRuntime();
    }

    public static void onStartInputView(Object receiver) {
        if (receiver instanceof InputMethodService ims) {
            activeService = new WeakReference<>(ims);
            if (!isEnabled()) return;
            Dialog dialog = ims.getWindow();
            if (dialog != null && dialog.getWindow() != null) {
                applyToWindow(dialog.getWindow(), ims);
            }
        }
    }

    public static void afterConfigureWindow(Window window) {
        if (window == null) return;
        if (!isEnabled()) {
            restoreWindow(window);
            return;
        }
        applyToWindow(window, window.getContext());
    }

    public static void onInputWindowHidden(Window window) {
        if (window == null) return;
        WindowState state;
        synchronized (STATES) {
            state = STATES.get(window);
        }
        if (state != null) {
            detachSensors(state);
        }
    }

    public static void afterSoftKeyBound(Object receiver, Object metadata) {
        if (receiver instanceof View softKeyView) {
            afterSoftKeyBound(softKeyView);
        }
    }

    public static void afterSoftKeyBound(View softKeyView) {
        if (softKeyView == null || !isEnabled()) return;
        Context ctx = softKeyView.getContext();
        ExpressiveConfig.Snapshot snap = loadSnapshot(ctx);
        if (!snap.enabled) return;
        boolean dark = isDarkMode(ctx, snap);
        ExpressiveSkinModel.ParsedSkin skin = ExpressiveSkinModel.resolveForSnapshot(snap, dark);

        String tag = softKeyView.getTag() instanceof String ? (String) softKeyView.getTag() : "";
        boolean isAction = tag.contains(".for-action-key");
        boolean isSpace = tag.contains(".space_bar");
        boolean isFunc = !isAction && !isSpace && (tag.contains("func") || tag.contains(".for-mic")
                || tag.contains(".access-point"));
        ExpressiveSkinModel.KeyStyle ks = skin.resolveKeyStyle(isAction, isFunc, isSpace);
        ExpressiveFontManager.applyToSoftKeyView(softKeyView, snap, skin, ks);
        styleKeyView(softKeyView, snap, skin, ks, isAction, isFunc, isSpace, null);
    }

    private static ExpressiveConfig.Snapshot loadSnapshot(Context context) {
        long now = SystemClock.uptimeMillis();
        if (cachedSnapshot != null && now - snapshotLoadedAtMs < 1500L) {
            return cachedSnapshot;
        }
        try {
            SharedPreferences prefs = GboardFlagRuntimeContext.preferencesOrNull();
            if (prefs == null && context != null) {
                prefs = ExpressiveSettings.preferences(context);
            }
            ExpressiveConfig.Snapshot snap = ExpressiveSettings.readSnapshot(prefs);
            cachedSnapshot = snap;
            snapshotLoadedAtMs = now;
            return snap;
        } catch (Throwable ignored) {
            return cachedSnapshot != null ? cachedSnapshot : ExpressiveSettings.defaultSnapshot();
        }
    }

    private static void applyToWindow(Window window, Context context) {
        if (window == null || context == null || !GboardFlagRuntimeContext.isUserUnlocked(context)) {
            return;
        }
        ExpressiveConfig.Snapshot snap = loadSnapshot(context);
        if (!snap.enabled) {
            restoreWindow(window);
            return;
        }
        View decor = window.getDecorView();
        View root = findKeyboardRoot(decor);
        if (root == null) return;

        WindowState state;
        synchronized (STATES) {
            state = STATES.get(window);
            if (state == null) {
                state = new WindowState();
                STATES.put(window, state);
            }
        }
        if (state.rootRef.get() != root) {
            state.originalRootBg = root.getBackground();
            state.originalWindowBg = decor.getBackground();
            state.rootRef = new WeakReference<>(root);
        }

        boolean dark = isDarkMode(context, snap);
        ExpressiveSkinModel.ParsedSkin skin = ExpressiveSkinModel.resolveForSnapshot(snap, dark);
        float density = context.getResources().getDisplayMetrics().density;

        // 1. Window blur (Android 12+) if Glass / configured
        if (Build.VERSION.SDK_INT >= 31 && snap.windowBlurRadiusPx > 0) {
            try {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setBackgroundBlurRadius(snap.windowBlurRadiusPx);
            } catch (Throwable ignored) {
            }
        }

        // 2. Backdrop drawable (Gradient, Pattern, Orbs, Photo)
        Bitmap photoBmp = loadPhotoBitmapIfNeeded(snap);
        Drawable backdrop = new BackdropDrawable(snap, skin, photoBmp, density);
        root.setBackground(backdrop);

        // Render small backdrop sample for AGSL Liquid Glass key refraction
        Bitmap sample = renderBackdropSample(backdrop, Math.max(64, root.getWidth() / 2),
                Math.max(64, root.getHeight() / 2));
        cachedBackdropSample = sample;

        // 3. Video backdrop (if configured and root is ViewGroup)
        if (root instanceof ViewGroup group) {
            reconcileVideoBackdrop(group, snap);
            ExpressiveGlOverlayView glView = reconcileGlOverlay(group, snap, skin);
            ExpressiveOverlayView overlay = reconcileOverlayView(group, snap, skin);
            applyToChildKeys(group, snap, skin, sample, overlay, glView);
        }

        // 4. Optional AGSL Wave Shader on root (Android 13+)
        if (Build.VERSION.SDK_INT >= 33 && snap.shaderWaveEnabled && snap.shaderWavePower > 0) {
            try {
                RuntimeShader rs = new RuntimeShader(WAVE_AGSL);
                rs.setFloatUniform("iTime", (SystemClock.uptimeMillis() % 60000L) / 1000f);
                rs.setFloatUniform("power", snap.shaderWavePower * density * 0.5f);
                root.setRenderEffect(RenderEffect.createRuntimeShaderEffect(rs, "content"));
            } catch (Throwable ignored) {
            }
        } else if (Build.VERSION.SDK_INT >= 31) {
            root.setRenderEffect(null);
        }

        // 5. Tilt parallax
        if (snap.tiltParallaxEnabled) {
            attachTiltParallax(context, root, state, snap.tiltParallaxPower * density);
        } else {
            detachSensors(state);
            root.setTranslationX(0f);
            root.setTranslationY(0f);
        }

        state.applied = true;
    }

    public static void restoreWindow(Window window) {
        if (window == null) return;
        WindowState state;
        synchronized (STATES) {
            state = STATES.get(window);
        }
        if (state == null || !state.applied) return;
        detachSensors(state);
        View root = state.rootRef.get();
        if (root != null) {
            root.setBackground(state.originalRootBg);
            root.setTranslationX(0f);
            root.setTranslationY(0f);
            if (Build.VERSION.SDK_INT >= 31) {
                root.setRenderEffect(null);
            }
            if (root instanceof ViewGroup group) {
                removeChildIfPresent(group, OVERLAY_VIEW_ID);
                removeChildIfPresent(group, GL_VIEW_ID);
                removeChildIfPresent(group, VIDEO_VIEW_ID);
                restoreChildKeys(group);
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                window.setBackgroundBlurRadius(0);
            } catch (Throwable ignored) {
            }
        }
        state.applied = false;
    }

    private static void applyToChildKeys(
            ViewGroup group,
            ExpressiveConfig.Snapshot snap,
            ExpressiveSkinModel.ParsedSkin skin,
            Bitmap backdropSample,
            ExpressiveOverlayView overlay,
            ExpressiveGlOverlayView glView) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getId() == OVERLAY_VIEW_ID || child.getId() == GL_VIEW_ID
                    || child.getId() == VIDEO_VIEW_ID) {
                continue;
            }
            String tag = child.getTag() instanceof String ? (String) child.getTag() : "";
            if (isTargetKeyTag(tag)) {
                boolean isAction = tag.contains(".for-action-key");
                boolean isSpace = tag.contains(".space_bar");
                boolean isFunc = !isAction && !isSpace && (tag.contains(".for-mic")
                        || tag.contains(".access-point-menu-icon"));
                ExpressiveSkinModel.KeyStyle ks = skin.resolveKeyStyle(isAction, isFunc, isSpace);
                styleKeyView(child, snap, skin, ks, isAction, isFunc, isSpace, backdropSample);
                ExpressiveFontManager.applyToSoftKeyView(child, snap, skin, ks);
                installTouchHook(child, snap, overlay, glView, isAction || isSpace);
            }
            if (child instanceof ViewGroup sub) {
                applyToChildKeys(sub, snap, skin, backdropSample, overlay, glView);
            }
        }
    }

    private static void styleKeyView(
            View view,
            ExpressiveConfig.Snapshot snap,
            ExpressiveSkinModel.ParsedSkin skin,
            ExpressiveSkinModel.KeyStyle ks,
            boolean isAction,
            boolean isFunc,
            boolean isSpace,
            Bitmap backdropSample) {
        float density = view.getResources().getDisplayMetrics().density;
        Drawable bg = view.getBackground();
        if (!(bg instanceof ExpressiveKeyDrawable)) {
            if (view.getTag(TAG_ORIG_BG) == null && bg != null) {
                view.setTag(TAG_ORIG_BG, bg);
            }
            ExpressiveKeyDrawable drawable = new ExpressiveKeyDrawable(
                    snap, skin, ks, isAction, isFunc, isSpace, density);
            if (backdropSample != null) {
                drawable.setBackdrop(backdropSample, 0.5f, view.getLeft(), view.getTop());
            }
            view.setBackground(drawable);
        } else {
            ExpressiveKeyDrawable drawable = (ExpressiveKeyDrawable) bg;
            drawable.updateConfig(snap, skin, ks, isAction, isFunc, isSpace, density);
            if (backdropSample != null) {
                drawable.setBackdrop(backdropSample, 0.5f, view.getLeft(), view.getTop());
            }
        }
    }

    private static void installTouchHook(
            View keyView,
            ExpressiveConfig.Snapshot snap,
            ExpressiveOverlayView overlay,
            ExpressiveGlOverlayView glView,
            boolean isSpecialKey) {
        if (Boolean.TRUE.equals(keyView.getTag(TAG_TOUCH_HOOKED))) return;
        keyView.setTag(TAG_TOUCH_HOOKED, Boolean.TRUE);
        keyView.setOnTouchListener((v, event) -> {
            ExpressiveConfig.Snapshot liveSnap = loadSnapshot(v.getContext());
            if (!liveSnap.enabled) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                animateKeyPress(v, liveSnap.pressAnimPreset, liveSnap.animSpeedPercent, true);
                ExpressiveAudioHapticsEngine.onKeyDown(v.getContext(), liveSnap, isSpecialKey);
                if (overlay != null) {
                    overlay.onTouchPoint(v.getLeft() + event.getX(), v.getTop() + event.getY(), true);
                }
                if (glView != null && glView.getWidth() > 0 && glView.getHeight() > 0) {
                    glView.setTouchNormalized(
                            (v.getLeft() + event.getX()) / glView.getWidth(),
                            (v.getTop() + event.getY()) / glView.getHeight());
                }
                ExpressivePluginScriptEngine.dispatchEvent(
                        v.getContext(),
                        ExpressiveSettings.preferences(v.getContext()),
                        "key",
                        "",
                        v.getLeft() + event.getX(),
                        v.getTop() + event.getY());
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (overlay != null) {
                    overlay.onTouchPoint(v.getLeft() + event.getX(), v.getTop() + event.getY(), false);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                animateKeyPress(v, liveSnap.pressAnimPreset, liveSnap.animSpeedPercent, false);
            }
            return false;
        });
    }

    private static void animateKeyPress(View view, ExpressiveConfig.PressAnimPreset anim,
            int speedPercent, boolean down) {
        if (anim == ExpressiveConfig.PressAnimPreset.NONE) return;
        float speedFactor = 100f / Math.max(25, speedPercent);
        long dur = Math.round((down ? 75f : 190f) * speedFactor);
        float density = view.getResources().getDisplayMetrics().density;
        if (down) {
            view.animate()
                    .scaleX(anim.scaleX)
                    .scaleY(anim.scaleY)
                    .translationY(anim.liftDp * density)
                    .rotation(anim.rotateDeg)
                    .alpha(anim.alpha)
                    .setDuration(dur)
                    .start();
        } else {
            view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .rotation(0f)
                    .alpha(1f)
                    .setInterpolator(new OvershootInterpolator(1.2f * (1f - anim.damping + 0.3f)))
                    .setDuration(dur)
                    .start();
        }
    }

    private static void restoreChildKeys(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            Object orig = child.getTag(TAG_ORIG_BG);
            if (orig instanceof Drawable d) {
                child.setBackground(d);
            }
            if (child instanceof ViewGroup sub) {
                restoreChildKeys(sub);
            }
        }
    }

    private static boolean isTargetKeyTag(String tag) {
        if (tag == null || tag.isEmpty() || tag.contains(".for-candidate-key")) return false;
        return tag.equals(".keytop") || tag.startsWith(".keytop.")
                || tag.equals(".space_bar") || tag.startsWith(".space_bar.")
                || tag.equals(".background-icon.for-mic") || tag.startsWith(".background-icon.for-mic.")
                || tag.equals(".access-point-menu-icon") || tag.startsWith(".access-point-menu-icon.")
                || tag.equals(".background-icon.for-action-key")
                || tag.startsWith(".background-icon.for-action-key.");
    }

    private static View findKeyboardRoot(View view) {
        if (view == null) return null;
        if (view.getTag() instanceof String tag) {
            if (tag.contains(KEYBOARD_ROOT_TAG) || tag.equals(FLOATING_KEYBOARD_ROOT_TAG)) {
                return view;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findKeyboardRoot(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ExpressiveOverlayView reconcileOverlayView(ViewGroup root,
            ExpressiveConfig.Snapshot snap, ExpressiveSkinModel.ParsedSkin skin) {
        ExpressiveOverlayView overlay = root.findViewById(OVERLAY_VIEW_ID);
        if (!snap.touchTrailEnabled && !snap.particlesEnabled) {
            if (overlay != null) root.removeView(overlay);
            return null;
        }
        if (overlay == null) {
            overlay = new ExpressiveOverlayView(root.getContext());
            overlay.setId(OVERLAY_VIEW_ID);
            root.addView(overlay, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        overlay.updateSnapshot(snap, skin.trailColor != null ? skin.trailColor : skin.accentColor);
        overlay.bringToFront();
        return overlay;
    }

    private static ExpressiveGlOverlayView reconcileGlOverlay(ViewGroup root,
            ExpressiveConfig.Snapshot snap, ExpressiveSkinModel.ParsedSkin skin) {
        ExpressiveGlOverlayView gl = root.findViewById(GL_VIEW_ID);
        if (!snap.glOverlayEnabled) {
            if (gl != null) root.removeView(gl);
            return null;
        }
        if (gl == null) {
            gl = new ExpressiveGlOverlayView(root.getContext());
            gl.setId(GL_VIEW_ID);
            root.addView(gl, 0, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        gl.configure(snap.glQualityFps, skin.accentColor);
        return gl;
    }

    private static void reconcileVideoBackdrop(ViewGroup root, ExpressiveConfig.Snapshot snap) {
        View existing = root.findViewById(VIDEO_VIEW_ID);
        if (snap.videoPath == null || snap.videoPath.isEmpty() || !new File(snap.videoPath).isFile()) {
            if (existing != null) root.removeView(existing);
            return;
        }
        if (existing != null) return;
        TextureView tv = new TextureView(root.getContext());
        tv.setId(VIDEO_VIEW_ID);
        tv.setAlpha(Math.max(0.1f, (100 - snap.videoDimPercent) / 100f));
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            private MediaPlayer player;

            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                try {
                    player = new MediaPlayer();
                    player.setDataSource(snap.videoPath);
                    player.setSurface(new Surface(st));
                    player.setLooping(true);
                    player.setVolume(0f, 0f);
                    player.prepareAsync();
                    player.setOnPreparedListener(MediaPlayer::start);
                } catch (Throwable ignored) {
                }
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (player != null) {
                    try { player.release(); } catch (Throwable ignored) { }
                    player = null;
                }
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        root.addView(tv, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private static void removeChildIfPresent(ViewGroup root, int id) {
        View v = root.findViewById(id);
        if (v != null) root.removeView(v);
    }

    private static void attachTiltParallax(Context context, View root, WindowState state,
            float maxOffsetPx) {
        if (state.tiltListener != null) return;
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return;
        Sensor accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel == null) return;
        SensorEventListener listener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                float tx = Math.max(-1f, Math.min(1f, -event.values[0] / 5f)) * maxOffsetPx;
                float ty = Math.max(-1f, Math.min(1f, (event.values[1] - 4f) / 5f)) * maxOffsetPx;
                root.setTranslationX(tx);
                root.setTranslationY(ty);
            }

            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
        };
        sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI);
        state.sensorManager = sm;
        state.tiltListener = listener;
    }

    private static void detachSensors(WindowState state) {
        if (state.sensorManager != null && state.tiltListener != null) {
            try {
                state.sensorManager.unregisterListener(state.tiltListener);
            } catch (Throwable ignored) {
            }
            state.tiltListener = null;
        }
    }

    private static boolean isDarkMode(Context context, ExpressiveConfig.Snapshot snap) {
        if (snap.themeMode == ExpressiveConfig.ColorThemeMode.DARK) return true;
        if (snap.themeMode == ExpressiveConfig.ColorThemeMode.LIGHT) return false;
        int night = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    private static Bitmap loadPhotoBitmapIfNeeded(ExpressiveConfig.Snapshot snap) {
        if (snap.photoPath == null || snap.photoPath.isEmpty()) return null;
        if (snap.photoPath.equals(cachedPhotoPath) && cachedPhotoBitmap != null
                && !cachedPhotoBitmap.isRecycled()) {
            return cachedPhotoBitmap;
        }
        File f = new File(snap.photoPath);
        if (!f.isFile()) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 2;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
            cachedPhotoPath = snap.photoPath;
            cachedPhotoBitmap = bmp;
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap renderBackdropSample(Drawable d, int w, int h) {
        try {
            int sw = Math.min(360, Math.max(64, w));
            int sh = Math.min(220, Math.max(64, h));
            Bitmap bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            d.setBounds(0, 0, sw, sh);
            d.draw(c);
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final class BackdropDrawable extends Drawable {
        private final ExpressiveConfig.Snapshot snap;
        private final ExpressiveSkinModel.ParsedSkin skin;
        private final Bitmap photo;
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BackdropDrawable(ExpressiveConfig.Snapshot snap, ExpressiveSkinModel.ParsedSkin skin,
                Bitmap photo, float density) {
            this.snap = snap;
            this.skin = skin;
            this.photo = photo;
            this.density = density;
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;

            ExpressiveSkinModel.SkinFill bg = skin.keyboardBackground;
            if (bg.kind == ExpressiveSkinModel.SkinFill.Kind.GRADIENT && bg.colors.length >= 2) {
                double rad = Math.toRadians(bg.angle);
                float dx = (float) Math.cos(rad) * b.width() * 0.5f;
                float dy = (float) Math.sin(rad) * b.height() * 0.5f;
                paint.setShader(new LinearGradient(
                        b.centerX() - dx, b.centerY() - dy,
                        b.centerX() + dx, b.centerY() + dy,
                        bg.colors, null, Shader.TileMode.CLAMP));
                canvas.drawRect(b, paint);
                paint.setShader(null);
            } else {
                paint.setColor(bg.primaryColor());
                canvas.drawRect(b, paint);
            }

            if (photo != null && !photo.isRecycled()) {
                android.graphics.RectF dst = new android.graphics.RectF(b);
                canvas.drawBitmap(photo, null, dst, paint);
                if (snap.photoDimPercent > 0) {
                    paint.setColor(Color.argb(Math.round(255 * (snap.photoDimPercent / 100f)), 0, 0, 0));
                    canvas.drawRect(b, paint);
                }
            }

            for (ExpressiveSkinModel.SkinOrb orb : skin.orbs) {
                float cx = b.left + b.width() * orb.x;
                float cy = b.top + b.height() * orb.y;
                float r = Math.max(b.width(), b.height()) * orb.r;
                paint.setShader(new RadialGradient(cx, cy, r,
                        new int[]{orb.color, Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, r, paint);
                paint.setShader(null);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
