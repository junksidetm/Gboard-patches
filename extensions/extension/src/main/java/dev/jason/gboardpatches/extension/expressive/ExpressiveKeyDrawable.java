package dev.jason.gboardpatches.extension.expressive;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Custom key Drawable rendering Expressive shapes, AGSL Liquid Glass, Neumorphism, Bevels, and patterns. */
public final class ExpressiveKeyDrawable extends Drawable {
    private static final String LIQUID_GLASS_AGSL =
            "uniform shader img;\n"
            + "uniform float2 origin;\n"
            + "uniform float2 size;\n"
            + "uniform float radius;\n"
            + "uniform float refr;\n"
            + "uniform float disp;\n"
            + "uniform float smear;\n"
            + "uniform float alpha;\n"
            + "uniform float press;\n"
            + "uniform float amount;\n"
            + "uniform float night;\n"
            + "float sdf(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "half4 tap(float2 p) { return img.eval(p); }\n"
            + "half4 main(float2 fc) {\n"
            + "  float2 b = size * 0.5;\n"
            + "  float2 p = fc - origin - b;\n"
            + "  float d = sdf(p, b, radius);\n"
            + "  float2 e = float2(1.0, 0.0);\n"
            + "  float2 n = float2(sdf(p + e.xy, b, radius) - sdf(p - e.xy, b, radius),\n"
            + "                    sdf(p + e.yx, b, radius) - sdf(p - e.yx, b, radius));\n"
            + "  n = n / max(length(n), 0.0001);\n"
            + "  float band = min(b.x, b.y);\n"
            + "  float t = clamp(1.0 + d / max(band * 0.9, 1.0), 0.0, 1.0);\n"
            + "  float lens = t * t * (3.0 - 2.0 * t);\n"
            + "  float2 off = -n * refr * lens;\n"
            + "  float sr = smear * (0.6 + 0.8 * lens);\n"
            + "  float2 q = fc + off;\n"
            + "  half4 c = tap(q) * 0.28;\n"
            + "  c += tap(q + float2(sr, 0.0)) * 0.18;\n"
            + "  c += tap(q - float2(sr, 0.0)) * 0.18;\n"
            + "  c += tap(q + float2(0.0, sr)) * 0.18;\n"
            + "  c += tap(q - float2(0.0, sr)) * 0.18;\n"
            + "  if (disp > 0.0) {\n"
            + "    c.r = (tap(q + off * disp * 2.0).r + c.r) * 0.5;\n"
            + "    c.b = (tap(q - off * disp * 2.0).b + c.b) * 0.5;\n"
            + "  }\n"
            + "  float edge = smoothstep(-band * 0.55, 0.0, d);\n"
            + "  float2 light = normalize(float2(-0.55, -0.83));\n"
            + "  float facing = dot(-n, light);\n"
            + "  float spec = pow(clamp(facing, 0.0, 1.0), 2.5) * edge;\n"
            + "  float rimLine = smoothstep(-2.2, -0.4, d) * (1.0 - smoothstep(-0.4, 0.8, d));\n"
            + "  half3 col = c.rgb + half3(1.0) * (spec * (0.55 + 0.25 * press) * amount + rimLine * 0.30 * amount);\n"
            + "  float a = clamp(alpha + edge * 0.30 + spec * 0.25 + rimLine * 0.25, 0.0, 1.0);\n"
            + "  return half4(col * a, a);\n"
            + "}\n";

    private static final ConcurrentHashMap<String, Bitmap> PATTERN_CACHE = new ConcurrentHashMap<>();
    private static volatile Bitmap grainTile;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint effectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF keyRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private ExpressiveConfig.Snapshot snapshot;
    private ExpressiveSkinModel.ParsedSkin skin;
    private ExpressiveSkinModel.KeyStyle style;
    private boolean isActionKey;
    private boolean isFuncKey;
    private boolean isSpaceKey;
    private float density = 2.75f;
    private float pressProgress;
    private boolean pressedState;
    private Bitmap backdropBitmap;
    private float backdropScale = 1f;
    private float keyOriginX;
    private float keyOriginY;
    private Object runtimeShader;
    private BitmapShader backdropShader;
    private Bitmap lastBackdropRef;

    public ExpressiveKeyDrawable(
            ExpressiveConfig.Snapshot snapshot,
            ExpressiveSkinModel.ParsedSkin skin,
            ExpressiveSkinModel.KeyStyle style,
            boolean isActionKey,
            boolean isFuncKey,
            boolean isSpaceKey,
            float density) {
        this.snapshot = snapshot;
        this.skin = skin;
        this.style = style;
        this.isActionKey = isActionKey;
        this.isFuncKey = isFuncKey;
        this.isSpaceKey = isSpaceKey;
        this.density = density > 0f ? density : 2.75f;
        strokePaint.setStyle(Paint.Style.STROKE);
    }

    public void updateConfig(
            ExpressiveConfig.Snapshot snapshot,
            ExpressiveSkinModel.ParsedSkin skin,
            ExpressiveSkinModel.KeyStyle style,
            boolean isActionKey,
            boolean isFuncKey,
            boolean isSpaceKey,
            float density) {
        this.snapshot = snapshot;
        this.skin = skin;
        this.style = style;
        this.isActionKey = isActionKey;
        this.isFuncKey = isFuncKey;
        this.isSpaceKey = isSpaceKey;
        this.density = density > 0f ? density : 2.75f;
        invalidateSelf();
    }

    public void setBackdrop(Bitmap bitmap, float scale, float originX, float originY) {
        this.backdropBitmap = bitmap;
        this.backdropScale = scale > 0f ? scale : 1f;
        this.keyOriginX = originX;
        this.keyOriginY = originY;
    }

    public void setPressProgress(float progress) {
        this.pressProgress = Math.max(0f, Math.min(1f, progress));
        invalidateSelf();
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean pressed = false;
        if (state != null) {
            for (int s : state) {
                if (s == android.R.attr.state_pressed) {
                    pressed = true;
                    break;
                }
            }
        }
        if (pressed != pressedState) {
            pressedState = pressed;
            pressProgress = pressed ? 1f : 0f;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 2 || b.height() <= 2 || style == null || snapshot == null) return;
        if (style.material == ExpressiveSkinModel.SkinMaterial.NONE) return;

        float insetPx = Math.max(1f, style.insetDp * density);
        keyRect.set(b.left + insetPx, b.top + insetPx, b.right - insetPx, b.bottom - insetPx);
        if (keyRect.width() <= 2f || keyRect.height() <= 2f) return;

        float cornerDp = style.radiusDp != null ? style.radiusDp : snapshot.keyCornerDp;
        if (pressedState && style.pressedRadiusDp != null) {
            cornerDp = style.pressedRadiusDp;
        }
        float cornerPx = cornerDp * density;

        Path path = ExpressiveShapesPath.buildKeyPath(
                snapshot.shapePreset,
                style.shape,
                keyRect,
                cornerPx,
                snapshot.shapeWaves,
                snapshot.shapeAmplitude,
                isActionKey,
                isSpaceKey ? ExpressiveConfig.ShapeScope.NONE : snapshot.shapeScope);

        // Glow or Neumorphism shadows
        if (style.material == ExpressiveSkinModel.SkinMaterial.NEUMORPH && style.shadowDp > 0f) {
            drawNeumorphShadows(canvas, path, style.shadowDp * density);
        } else if (style.glowColor != null && style.glowRadiusDp > 0f) {
            effectPaint.reset();
            effectPaint.setAntiAlias(true);
            effectPaint.setStyle(Paint.Style.STROKE);
            effectPaint.setStrokeWidth(Math.max(2f, style.borderWidthDp * density));
            effectPaint.setColor(style.glowColor);
            effectPaint.setShadowLayer(style.glowRadiusDp * density, 0f, 0f, style.glowColor);
            canvas.drawPath(path, effectPaint);
        } else if (style.shadowDp > 0f) {
            fillPaint.setShadowLayer(style.shadowDp * density, 0f, density * 1.2f, 0x33000000);
        } else {
            fillPaint.clearShadowLayer();
        }

        // Fill
        ExpressiveSkinModel.SkinFill activeFill = pressedState && style.pressedFill != null
                ? style.pressedFill
                : style.fill;
        if (style.material == ExpressiveSkinModel.SkinMaterial.GLASS) {
            drawGlassFill(canvas, path, cornerPx, activeFill);
        } else if (style.material == ExpressiveSkinModel.SkinMaterial.BEVEL) {
            drawBevelFill(canvas, path, activeFill);
        } else if (style.material != ExpressiveSkinModel.SkinMaterial.OUTLINE) {
            applyFillPaint(fillPaint, activeFill, keyRect);
            canvas.drawPath(path, fillPaint);
        }

        // Border
        if (style.borderWidthDp > 0f) {
            int borderColor = style.borderColor != null
                    ? style.borderColor
                    : (skin != null ? skin.accentColor : Color.WHITE);
            strokePaint.setColor(borderColor);
            strokePaint.setStrokeWidth(style.borderWidthDp * density);
            if (style.borderStyle == ExpressiveSkinModel.BorderStyle.DOTS) {
                float dot = Math.max(2f, style.borderWidthDp * density);
                strokePaint.setPathEffect(new DashPathEffect(new float[]{dot, dot * 1.8f}, 0f));
                strokePaint.setStrokeCap(Paint.Cap.ROUND);
            } else if (style.borderStyle == ExpressiveSkinModel.BorderStyle.DASHED) {
                float dash = 5f * density;
                strokePaint.setPathEffect(new DashPathEffect(new float[]{dash, dash * 0.8f}, 0f));
                strokePaint.setStrokeCap(Paint.Cap.ROUND);
            } else {
                strokePaint.setPathEffect(null);
            }
            canvas.drawPath(path, strokePaint);
        }
    }

    private void drawNeumorphShadows(Canvas canvas, Path path, float blurPx) {
        effectPaint.reset();
        effectPaint.setAntiAlias(true);
        effectPaint.setStyle(Paint.Style.FILL);
        int base = style.fill != null ? style.fill.primaryColor() : 0xFFE4E9F2;
        effectPaint.setColor(base);
        effectPaint.setShadowLayer(blurPx, -blurPx * 0.45f, -blurPx * 0.45f, 0xCCFFFFFF);
        canvas.drawPath(path, effectPaint);
        effectPaint.setShadowLayer(blurPx, blurPx * 0.45f, blurPx * 0.45f, 0x44000000);
        canvas.drawPath(path, effectPaint);
    }

    private void drawBevelFill(Canvas canvas, Path path, ExpressiveSkinModel.SkinFill activeFill) {
        applyFillPaint(fillPaint, activeFill, keyRect);
        canvas.drawPath(path, fillPaint);
        float edge = Math.max(2f, 2f * density);
        canvas.save();
        canvas.clipPath(path);
        strokePaint.setPathEffect(null);
        strokePaint.setStrokeWidth(edge * 2f);
        strokePaint.setColor(0x55FFFFFF);
        canvas.drawLine(keyRect.left, keyRect.top, keyRect.right, keyRect.top, strokePaint);
        canvas.drawLine(keyRect.left, keyRect.top, keyRect.left, keyRect.bottom, strokePaint);
        strokePaint.setColor(0x66000000);
        canvas.drawLine(keyRect.left, keyRect.bottom, keyRect.right, keyRect.bottom, strokePaint);
        canvas.drawLine(keyRect.right, keyRect.top, keyRect.right, keyRect.bottom, strokePaint);
        canvas.restore();
    }

    private void drawGlassFill(Canvas canvas, Path path, float cornerPx,
            ExpressiveSkinModel.SkinFill activeFill) {
        ExpressiveSkinModel.GlassSpec g = style.glass != null
                ? style.glass
                : new ExpressiveSkinModel.GlassSpec(16f, 0.55f, 0.08f, 0.75f, 0.8f, 0.35f, 0.2f, 0.7f, 0.8f, null);

        boolean drewShader = false;
        if (Build.VERSION.SDK_INT >= 33 && backdropBitmap != null && !backdropBitmap.isRecycled()) {
            drewShader = drawLiquidAgsl(canvas, path, cornerPx, g);
        }
        if (!drewShader) {
            int tint = g.tint != null ? g.tint
                    : (activeFill != null ? activeFill.primaryColor() : 0x44FFFFFF);
            fillPaint.setShader(null);
            fillPaint.setColor(tint);
            canvas.drawPath(path, fillPaint);
        }

        // Frost vertical gradient
        if (g.frost > 0.02f) {
            fillPaint.setShader(new LinearGradient(
                    keyRect.left, keyRect.top, keyRect.left, keyRect.bottom,
                    ExpressiveConfig.Snapshot.withAlpha(Color.WHITE, 0.28f * g.frost),
                    ExpressiveConfig.Snapshot.withAlpha(Color.WHITE, 0.08f * g.frost),
                    Shader.TileMode.CLAMP));
            canvas.drawPath(path, fillPaint);
        }

        // Grain texture
        if (g.grain > 0.02f) {
            Bitmap grain = getGrainTile();
            BitmapShader gs = new BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            fillPaint.setShader(gs);
            fillPaint.setAlpha(Math.min(255, Math.round(255 * g.grain * 0.4f)));
            canvas.drawPath(path, fillPaint);
            fillPaint.setAlpha(255);
        }
        fillPaint.setShader(null);

        // Specular rim highlight
        if (g.rim > 0.02f) {
            strokePaint.setPathEffect(null);
            strokePaint.setStrokeWidth(Math.max(1f, density));
            strokePaint.setShader(new LinearGradient(
                    keyRect.left, keyRect.top, keyRect.right, keyRect.bottom,
                    new int[]{
                            ExpressiveConfig.Snapshot.withAlpha(Color.WHITE, 0.75f * g.rim),
                            ExpressiveConfig.Snapshot.withAlpha(Color.WHITE, 0.08f),
                            ExpressiveConfig.Snapshot.withAlpha(Color.WHITE, 0.45f * g.rim)
                    },
                    null,
                    Shader.TileMode.CLAMP));
            canvas.drawPath(path, strokePaint);
            strokePaint.setShader(null);
        }
    }

    private boolean drawLiquidAgsl(Canvas canvas, Path path, float cornerPx,
            ExpressiveSkinModel.GlassSpec g) {
        if (Build.VERSION.SDK_INT < 33) return false;
        try {
            RuntimeShader rs = runtimeShader instanceof RuntimeShader
                    ? (RuntimeShader) runtimeShader
                    : new RuntimeShader(LIQUID_GLASS_AGSL);
            runtimeShader = rs;
            if (lastBackdropRef != backdropBitmap || backdropShader == null) {
                backdropShader = new BitmapShader(backdropBitmap, Shader.TileMode.CLAMP,
                        Shader.TileMode.CLAMP);
                lastBackdropRef = backdropBitmap;
            }
            shaderMatrix.reset();
            shaderMatrix.setScale(1f / backdropScale, 1f / backdropScale);
            shaderMatrix.postTranslate(-keyOriginX, -keyOriginY);
            backdropShader.setLocalMatrix(shaderMatrix);

            float minDim = Math.min(keyRect.width(), keyRect.height());
            rs.setInputShader("img", backdropShader);
            rs.setFloatUniform("origin", keyRect.left, keyRect.top);
            rs.setFloatUniform("size", keyRect.width(), keyRect.height());
            rs.setFloatUniform("radius", cornerPx);
            rs.setFloatUniform("refr", g.refraction * minDim * 0.45f * (1f + 0.25f * pressProgress));
            rs.setFloatUniform("disp", g.dispersion * 0.5f);
            rs.setFloatUniform("smear", (1.5f + g.blur * 0.25f) * density);
            rs.setFloatUniform("alpha", Math.max(0.25f, g.opacity));
            rs.setFloatUniform("press", pressProgress);
            rs.setFloatUniform("amount", Math.max(0.2f, g.liquid));
            rs.setFloatUniform("night", 0f);
            fillPaint.setShader(rs);
            canvas.drawPath(path, fillPaint);
            fillPaint.setShader(null);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void applyFillPaint(Paint paint, ExpressiveSkinModel.SkinFill fill, RectF rect) {
        paint.setShader(null);
        if (fill == null) {
            int fallback = isActionKey && skin != null ? skin.accentColor
                    : (isFuncKey && skin != null ? skin.funcColor
                    : (skin != null ? skin.keyColor : Color.WHITE));
            paint.setColor(fallback);
            return;
        }
        if (fill.kind == ExpressiveSkinModel.SkinFill.Kind.GRADIENT && fill.colors.length >= 2) {
            if (fill.radial) {
                paint.setShader(new RadialGradient(
                        rect.centerX(), rect.centerY(),
                        Math.max(rect.width(), rect.height()) * 0.65f,
                        fill.colors, null, Shader.TileMode.CLAMP));
            } else {
                double rad = Math.toRadians(fill.angle);
                float dx = (float) Math.cos(rad) * rect.width() * 0.5f;
                float dy = (float) Math.sin(rad) * rect.height() * 0.5f;
                paint.setShader(new LinearGradient(
                        rect.centerX() - dx, rect.centerY() - dy,
                        rect.centerX() + dx, rect.centerY() + dy,
                        fill.colors, null, Shader.TileMode.CLAMP));
            }
            return;
        }
        if (fill.kind == ExpressiveSkinModel.SkinFill.Kind.PATTERN) {
            Bitmap tile = getPatternTile(fill);
            paint.setShader(new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            return;
        }
        paint.setColor(fill.primaryColor());
    }

    private Bitmap getPatternTile(ExpressiveSkinModel.SkinFill fill) {
        String key = fill.patternKind + "_" + fill.colors[0] + "_" + fill.cellDp + "_" + fill.seed;
        Bitmap cached = PATTERN_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        int cellPx = Math.max(8, Math.round(fill.cellDp * density));
        int size = cellPx * 4;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawColor(fill.colors[0]);
        Random rnd = new Random(fill.seed);
        if ("dots".equalsIgnoreCase(fill.patternKind)) {
            int dotCol = fill.colors.length > 1 ? fill.colors[1] : 0x33000000;
            p.setColor(dotCol);
            float r = Math.max(1.2f, cellPx * 0.14f);
            for (int y = cellPx / 2; y < size; y += cellPx) {
                for (int x = cellPx / 2; x < size; x += cellPx) {
                    c.drawCircle(x, y, r, p);
                }
            }
        } else {
            // pixels / planks
            for (int y = 0; y < size; y += cellPx) {
                for (int x = 0; x < size; x += cellPx) {
                    p.setColor(fill.colors[rnd.nextInt(fill.colors.length)]);
                    c.drawRect(x, y, x + cellPx, y + cellPx, p);
                }
            }
        }
        PATTERN_CACHE.put(key, bmp);
        return bmp;
    }

    private static Bitmap getGrainTile() {
        Bitmap current = grainTile;
        if (current != null && !current.isRecycled()) return current;
        int sz = 64;
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Random rnd = new Random(42L);
        int[] px = new int[sz * sz];
        for (int i = 0; i < px.length; i++) {
            int v = rnd.nextBoolean() ? 255 : 0;
            int a = 12 + rnd.nextInt(26);
            px[i] = Color.argb(a, v, v, v);
        }
        bmp.setPixels(px, 0, sz, 0, 0, sz, sz);
        grainTile = bmp;
        return bmp;
    }

    @Override
    public void setAlpha(int alpha) {
        fillPaint.setAlpha(alpha);
        strokePaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        strokePaint.setColorFilter(colorFilter);
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
