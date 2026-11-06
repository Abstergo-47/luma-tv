package dev.luma.tv;

import android.graphics.*;

/** An installed app as Luma shows it: its package, name, pictures and card colour, and when it was last updated (so an
 *  unchanged app keeps its pictures between discoveries). */
final class App {
    String pkg,label;
    Bitmap icon,banner;
    int color;
    long updated;
}
