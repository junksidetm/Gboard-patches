package dev.jason.gboardpatches.extension.expressive;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.RectF;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.util.List;

import dev.jason.gboardpatches.extension.roundedkeyboard.GboardRoundedKeyboardRuntime;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettingsContract;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettingsTestHost;

@RunWith(RobolectricTestRunner.class)
public final class GboardExpressiveKeyboardTest {
    private Context context;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        prefs = GboardPatchesSettings.preferences(context);
        prefs.edit().clear().commit();
        ExpressiveSettings.setEnabled(prefs, false);
    }

    @Test
    public void masterToggleGatesHubFeaturesAndTakesPriorityWhenEnabled() {
        GboardExpressiveKeyboardFeature feature = new GboardExpressiveKeyboardFeature(context);
        Assert.assertTrue(feature.hasRootEntryToggle());
        Assert.assertEquals(7, feature.getNavigationChildren().size());

        GboardPatchesSettingsTestHost host = new GboardPatchesSettingsTestHost(context);
        GboardPatchesSettingsContract.Screen gatedScreen = feature.buildScreen(host);
        Assert.assertEquals(2, gatedScreen.getSections().size());
        Assert.assertEquals("Status", gatedScreen.getSections().get(1).getTitle());

        ExpressiveSettings.setEnabled(prefs, true);
        Assert.assertNull(GboardRoundedKeyboardRuntime.resolveEffectiveRadiiDp(
                ".keyboard-base-area.keyboard-outline"));

        GboardPatchesSettingsContract.Screen unlockedScreen = feature.buildScreen(host);
        Assert.assertEquals(3, unlockedScreen.getSections().size());
        Assert.assertEquals("All Expressive Features",
                unlockedScreen.getSections().get(2).getTitle());
        Assert.assertEquals(7, unlockedScreen.getSections().get(2).getItems().size());
    }

    @Test
    public void allDesignStylesApplyCleanlyAndResolveSkins() {
        for (ExpressiveConfig.DesignStyle style : ExpressiveConfig.DesignStyle.values()) {
            ExpressiveSettings.applyDesignStyle(prefs, style);
            ExpressiveConfig.Snapshot snap = ExpressiveSettings.readSnapshot(prefs);
            Assert.assertEquals(style, snap.designStyle);
            ExpressiveSkinModel.ParsedSkin skin = ExpressiveSkinModel.resolveForSnapshot(snap, false);
            Assert.assertNotNull(skin);
            Assert.assertNotNull(skin.resolveKeyStyle(false, false, false));
            Assert.assertNotNull(skin.resolveKeyStyle(true, false, false));
        }
    }

    @Test
    public void allExpressiveShapesBuildNonEmptyPaths() {
        RectF bounds = new RectF(0f, 0f, 120f, 96f);
        for (ExpressiveConfig.ShapePreset preset : ExpressiveConfig.ShapePreset.values()) {
            Path path = ExpressiveShapesPath.buildKeyPath(
                    preset,
                    null,
                    bounds,
                    16f,
                    preset.defaultWaves,
                    preset.defaultAmplitude,
                    true,
                    ExpressiveConfig.ShapeScope.FULL);
            Assert.assertFalse("Empty path for " + preset.id, path.isEmpty());
        }
    }

    @Test
    public void synthesizedKeySoundsProduceValidWaveforms() {
        for (ExpressiveConfig.KeySoundStyle style : ExpressiveConfig.KeySoundStyle.values()) {
            if (!style.isSynthesized()) continue;
            float[] normal = ExpressiveAudioHapticsEngine.synthesize(style, false);
            float[] special = ExpressiveAudioHapticsEngine.synthesize(style, true);
            Assert.assertTrue(normal.length > 64);
            Assert.assertTrue(special.length > normal.length);
            boolean nonZero = false;
            for (float v : normal) {
                Assert.assertTrue(Float.isFinite(v));
                if (Math.abs(v) > 0.01f) nonZero = true;
            }
            Assert.assertTrue(nonZero);
        }
    }

    @Test
    public void builtInPluginsLoadAndConfigBackupRoundTrips() {
        List<ExpressivePluginManager.PluginInfo> plugins =
                ExpressivePluginManager.listAllPlugins(context);
        Assert.assertTrue("Expected 17 built-in plugins, got " + plugins.size(),
                plugins.size() >= 17);

        ExpressiveSettings.setEnabled(prefs, true);
        ExpressiveSettings.applyDesignStyle(prefs, ExpressiveConfig.DesignStyle.NOTHING);
        String exported = ExpressiveSettings.exportSettingsJson(prefs);

        prefs.edit().clear().commit();
        Assert.assertTrue(ExpressiveSettings.importSettingsJson(prefs, exported));
        ExpressiveConfig.Snapshot restored = ExpressiveSettings.readSnapshot(prefs);
        Assert.assertTrue(restored.enabled);
        Assert.assertEquals(ExpressiveConfig.DesignStyle.NOTHING, restored.designStyle);
    }
}
