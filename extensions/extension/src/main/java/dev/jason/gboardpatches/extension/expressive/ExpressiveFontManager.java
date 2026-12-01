package dev.jason.gboardpatches.extension.expressive;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;

/** Manages Expressive Keyboard custom fonts, weights, dot-matrix labels, and key text styling. */
public final class ExpressiveFontManager {
    private static final ConcurrentHashMap<String, Typeface> TYPEFACE_CACHE =
            new ConcurrentHashMap<>();
    private static volatile BitmapShader dotMatrixShader;

    private ExpressiveFontManager() {
    }

    public static Typeface resolveTypeface(ExpressiveConfig.Snapshot snap) {
        if (snap == null) return Typeface.DEFAULT;
        if (snap.fontStyle == ExpressiveConfig.FontStyle.CUSTOM
                && snap.customFontPath != null && !snap.customFontPath.isEmpty()) {
            Typeface cached = TYPEFACE_CACHE.get(snap.customFontPath);
            if (cached != null) return applyWeight(cached, snap.fontWeight);
            File f = new File(snap.customFontPath);
            if (f.isFile()) {
                try {
                    Typeface tf = Typeface.createFromFile(f);
                    TYPEFACE_CACHE.put(snap.customFontPath, tf);
                    return applyWeight(tf, snap.fontWeight);
                } catch (Throwable ignored) {
                }
            }
        }

        Typeface base;
        if (snap.fontStyle == ExpressiveConfig.FontStyle.SERIF) {
            base = Typeface.SERIF;
        } else if (snap.fontStyle == ExpressiveConfig.FontStyle.MONO) {
            base = Typeface.MONOSPACE;
        } else if (snap.fontStyle == ExpressiveConfig.FontStyle.ROUNDED) {
            Typeface rounded = trySystemFont("google-sans-flex");
            if (rounded == null) rounded = trySystemFont("sans-serif-rounded");
            base = rounded != null ? rounded : Typeface.SANS_SERIF;
        } else {
            base = Typeface.SANS_SERIF;
        }
        return applyWeight(base, snap.fontWeight);
    }

    private static Typeface trySystemFont(String family) {
        try {
            Typeface tf = Typeface.create(family, Typeface.NORMAL);
            return tf != null ? tf : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Typeface applyWeight(Typeface base, int weight) {
        if (Build.VERSION.SDK_INT >= 28 && weight > 0) {
            try {
                return Typeface.create(base, Math.max(100, Math.min(1000, weight)), false);
            } catch (Throwable ignored) {
            }
        }
        return weight >= 600 ? Typeface.create(base, Typeface.BOLD) : base;
    }

    public static void applyToSoftKeyView(View softKeyView, ExpressiveConfig.Snapshot snap,
            ExpressiveSkinModel.ParsedSkin skin, ExpressiveSkinModel.KeyStyle style) {
        if (softKeyView == null || snap == null || !snap.enabled) return;
        Typeface tf = resolveTypeface(snap);
        int textColor = style != null && style.textColor != null
                ? style.textColor
                : (skin != null ? skin.keyTextColor : Color.BLACK);
        boolean dotMatrix = snap.fontStyle == ExpressiveConfig.FontStyle.DOT_MATRIX
                || (style != null && style.labelEffect == ExpressiveSkinModel.LabelEffect.DOTS);
        applyRecursive(softKeyView, tf, textColor, snap.fontScalePercent / 100f,
                snap.hideKeyHints, dotMatrix, 0);
    }

    private static void applyRecursive(View view, Typeface tf, int textColor, float scale,
            boolean hideHints, boolean dotMatrix, int depth) {
        if (view instanceof TextView tv) {
            Object tagObj = tv.getTag();
            String tag = tagObj instanceof String ? (String) tagObj : "";
            if (hideHints && tag.contains("hint")) {
                tv.setVisibility(View.INVISIBLE);
                return;
            }
            if (tf != null) {
                tv.setTypeface(tf);
            }
            tv.setTextColor(textColor);
            if (Math.abs(scale - 1f) > 0.02f) {
                Object origSize = tv.getTag(0x7f0b7771);
                float basePx;
                if (origSize instanceof Float) {
                    basePx = (Float) origSize;
                } else {
                    basePx = tv.getTextSize();
                    tv.setTag(0x7f0b7771, basePx);
                }
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, basePx * scale);
            }
            if (dotMatrix) {
                tv.getPaint().setShader(getDotMatrixShader());
            } else {
                tv.getPaint().setShader(null);
            }
        } else if (view instanceof ViewGroup group && depth < 5) {
            for (int i = 0; i < group.getChildCount(); i++) {
                applyRecursive(group.getChildAt(i), tf, textColor, scale, hideHints,
                        dotMatrix, depth + 1);
            }
        }
    }

    private static Shader getDotMatrixShader() {
        BitmapShader existing = dotMatrixShader;
        if (existing != null) return existing;
        int cell = 6;
        Bitmap bmp = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        c.drawCircle(cell * 0.5f, cell * 0.5f, cell * 0.34f, p);
        BitmapShader shader = new BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        dotMatrixShader = shader;
        return shader;
    }
}
