package dev.augie.wend;

import static org.junit.Assert.assertEquals;

import android.content.ContentResolver;
import android.provider.Settings;
import org.robolectric.RuntimeEnvironment;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public final class GrokWheelTest {
    private final ContentResolver settings = RuntimeEnvironment.getApplication().getContentResolver();

    private String from(int slot) { return Settings.System.getString(settings, "hal_key_replacement_from" + slot); }

    private String to(int slot) { return Settings.System.getString(settings, "hal_key_replacement_to" + slot); }

    @Test public void theTalkKeyTakesTheFirstFreeSlot() {
        assertEquals(1, GrokWheel.remap(settings));
        assertEquals("258", from(1));
        assertEquals("326", to(1));
    }

    @Test public void theDriversOwnRemapsAreLeftAlone() {
        Settings.System.putString(settings, "hal_key_replacement_from1", "257");
        Settings.System.putString(settings, "hal_key_replacement_to1", "300");
        Settings.System.putString(settings, "hal_key_replacement_from2", "0");
        assertEquals(2, GrokWheel.remap(settings));
        assertEquals("257", from(1));
        assertEquals("300", to(1));
        assertEquals("258", from(2));
    }

    @Test public void aRemapAlreadyThereIsKeptNotRepeated() {
        Settings.System.putString(settings, "hal_key_replacement_from3", "258");
        Settings.System.putString(settings, "hal_key_replacement_to3", "326");
        assertEquals(3, GrokWheel.remap(settings));
        assertEquals(null, from(1));
    }

    @Test public void wendsOwnSlotForAnotherKeyMovesToTheTalkKey() {
        // An older Wend remapped the voice key (384); its slot now takes the talk key.
        Settings.System.putString(settings, "hal_key_replacement_from1", "257");
        Settings.System.putString(settings, "hal_key_replacement_to1", "300");
        Settings.System.putString(settings, "hal_key_replacement_from2", "384");
        Settings.System.putString(settings, "hal_key_replacement_to2", "326");
        assertEquals(2, GrokWheel.remap(settings));
        assertEquals("258", from(2));
        assertEquals("326", to(2));
        assertEquals("257", from(1));
    }

    @Test public void theDriversOwnRemapOfTheTalkKeyWins() {
        // The driver sent the talk key elsewhere in Hal9k's settings: Wend does not take it.
        Settings.System.putString(settings, "hal_key_replacement_from1", "258");
        Settings.System.putString(settings, "hal_key_replacement_to1", "257");
        assertEquals(-1, GrokWheel.remap(settings));
        assertEquals("257", to(1));
    }

    @Test public void withEverySlotTakenNothingChanges() {
        for (int slot = 1; slot <= 10; slot++) {
            Settings.System.putString(settings, "hal_key_replacement_from" + slot, String.valueOf(400 + slot));
            Settings.System.putString(settings, "hal_key_replacement_to" + slot, "1");
        }
        assertEquals(-1, GrokWheel.remap(settings));
    }
}
