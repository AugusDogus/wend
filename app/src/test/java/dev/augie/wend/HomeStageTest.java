package dev.augie.wend;

import android.content.pm.PackageInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class HomeStageTest {
    private static HomeStage.Variant variant(String asked) { return HomeStage.variant(RuntimeEnvironment.getApplication(), asked); }

    private static void installBridge() {
        PackageInfo bridge = new PackageInfo();
        bridge.packageName = "dev.augie.wend.mapsbridge";
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(bridge);
    }

    @Test public void hugIsHomeWithTheMapsBridge() {
        installBridge();
        assertEquals(BuildConfig.WINDOWED_MAPS ? HomeStage.Variant.NONE : HomeStage.Variant.FUSED_HUG, variant(""));
    }

    @Test public void withoutTheBridgeHomeKeepsMapsOwnTripSheetClear() {
        assertEquals(HomeStage.Variant.NONE, variant(""));
    }

    @Test public void aNamedLayoutIsUsedAsAsked() {
        installBridge();
        assertEquals(HomeStage.Variant.NONE, variant("none"));
        assertEquals(HomeStage.Variant.TIDE, variant("tide"));
    }
}
