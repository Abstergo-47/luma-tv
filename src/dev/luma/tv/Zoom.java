package dev.luma.tv;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** A card that grows from an app's tile to the whole screen and shrinks back onto it. Only translation, scale and the clip
 *  radius change per frame, so nothing is laid out while it runs. The card is clipped to the same 16-point corner at
 *  every size, so neither its colour nor the tile's picture ever shows square corners. It is the app's own colour;
 *  the tile's picture is only there at the small end. */
final class Zoom extends Part {
    final String pkg;final FrameLayout cover;final Art art;final GradientDrawable bg=new GradientDrawable();final int baseW,baseH;final float fullX,fullY;float x0,y0,startX,startY,radius;boolean closing,clipped=true,covering;
    Zoom(MainActivity activity,Tile tile,App app){
        super(activity);
        pkg=app.pkg;baseW=tile.face.getWidth();baseH=tile.face.getHeight();fullX=activity.root.getWidth()/(float)baseW;fullY=activity.root.getHeight()/(float)baseH;
        int color=activity.prominent(app.banner!=null?app.banner:app.icon,app.color);
        cover=new FrameLayout(activity);bg.setColor(color);cover.setBackground(bg);
        cover.setOutlineProvider(new ViewOutlineProvider(){@Override public void getOutline(View v,Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),radius);}});
        cover.setClipToOutline(true);
        art=new Art(activity,app);cover.addView(art,new FrameLayout.LayoutParams(baseW,baseH));
        activity.root.addView(cover,new FrameLayout.LayoutParams(baseW,baseH));cover.setPivotX(0);cover.setPivotY(0);
        aim(tile,true);apply(0);
    }
    void shade(boolean visible){float a=visible?1:0;activity.content.setAlpha(a);activity.nav().setAlpha(a);if(activity.clock!=null)activity.clock.setAlpha(a);}
    /** Where the card rests: the tile as it is drawn now (opening), or as it will be once it holds focus (closing). */
    void aim(Tile tile,boolean asDrawn){
        int[] at=new int[2],origin=new int[2];tile.face.getLocationOnScreen(at);activity.root.getLocationOnScreen(origin);
        float w=tile.face.getWidth()*tile.face.getScaleX(),h=tile.face.getHeight()*tile.face.getScaleY();
        float cx=at[0]-origin[0]+w/2,cy=at[1]-origin[1]+h/2;
        if(asDrawn){startX=w/baseW;startY=h/baseH;}
        else{boolean focused=tile.hasFocus()&&activity.motion();startX=startY=focused?MainActivity.ZOOM:1;cy+=-tile.face.getTranslationY()+(focused?-activity.px(3):0);}
        x0=cx-baseW*startX/2;y0=cy-baseH*startY/2;
    }
    void apply(float f){
        float sx=startX+(fullX-startX)*f,sy=startY+(fullY-startY)*f;
        cover.setScaleX(sx);cover.setScaleY(sy);cover.setTranslationX(x0*(1-f));cover.setTranslationY(y0*(1-f));
        radius=activity.px(MainActivity.CARD_RADIUS)/Math.min(sx,sy); // the same corner on screen at every size
        float picture=closing?1-Math.min(1,f/.3f):1-Math.min(1,f/.14f); // the tile's picture is only there at the small end
        art.setAlpha(picture);
        // The picture needs a rounded clip, but clipping a full-screen layer costs about 10 ms of GPU a frame on this TV. Once the
        // picture is gone the colour card draws its own rounded corners and nothing is clipped.
        boolean clip=picture>0;
        if(clip!=clipped){clipped=clip;cover.setClipToOutline(clip);}
        if(clip)cover.invalidateOutline();
        bg.setCornerRadius(radius);
        // Once the card covers the screen nothing under it is seen, so Home stops being drawn (alpha 0 is skipped by the GPU; unlike
        // INVISIBLE it keeps focus). It is drawn again as soon as the card shrinks, or is dropped.
        boolean cover85=f>=.85f;
        if(cover85!=covering){covering=cover85;shade(!cover85);}
    }
}
