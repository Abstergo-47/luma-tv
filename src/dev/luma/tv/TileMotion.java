package dev.luma.tv;

import android.view.*;

/** How a card answers focus and presses: it grows and lifts, animated with Smooth motion and at once without it. */
final class TileMotion extends Part {
    final Tile tile;
    boolean focused,pressed;
    TileMotion(MainActivity activity,Tile tile){super(activity);this.tile=tile;}
    void focus(boolean value) {focused=value;pressed=false;start();}
    void press(boolean down){pressed=down;start();}
    void start(){
        if(!activity.motion()){snap();return;}
        tile.face.animate().cancel();tile.label.animate().cancel();
        float scale=(focused?MainActivity.ZOOM:1)-(pressed?.02f:0);
        tile.face.animate().scaleX(scale).scaleY(scale).translationY(focused?-activity.px(3):0).rotationX(0).rotationY(0).setDuration(pressed?80:280).setInterpolator(activity.ease).withLayer().start();
        tile.label.animate().scaleX(focused?1.025f:1).scaleY(focused?1.025f:1).setDuration(260).setInterpolator(activity.ease).start();
    }
    void stop(){tile.face.animate().cancel();tile.art.animate().cancel();tile.label.animate().cancel();}
    void snap(){
        stop();pressed=false;
        boolean zoom=focused; // without motion the card still grows and lifts, only at once instead of animated
        float scale=zoom?MainActivity.ZOOM:1;
        tile.face.setScaleX(scale);tile.face.setScaleY(scale);tile.face.setTranslationY(zoom?-activity.px(3):0);tile.face.setRotationX(0);tile.face.setRotationY(0);
        tile.art.setTranslationX(0);tile.art.setTranslationY(0);
        tile.label.setScaleX(focused?1.025f:1);tile.label.setScaleY(focused?1.025f:1);
    }
}
