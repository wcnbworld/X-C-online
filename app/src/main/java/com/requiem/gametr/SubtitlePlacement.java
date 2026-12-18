package com.requiem.gametr;

import android.view.Gravity;

/** Common positioning rules for the game overlay and settings preview. */
final class SubtitlePlacement {
    final int gravity;
    final int offset;
    final int width;

    SubtitlePlacement(TrSettings settings, int screenWidth, int screenHeight,
                      float density, boolean textInBottom) {
        String mode = settings.subtitlePosition();
        boolean custom = TrSettings.POS_CUSTOM.equals(mode);
        boolean top = custom || TrSettings.POS_TOP.equals(mode)
            || (TrSettings.POS_AUTO.equals(mode) && textInBottom);
        gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        offset = custom ? Math.round(screenHeight * (settings.subtitleYPercent() / 100f))
            : Math.round((top ? 44 : 52) * density);
        width = Math.round(screenWidth * (settings.subtitleWidthPercent() / 100f));
    }
}
