package dev.luma.tv;

import android.animation.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** The picture beside the Settings list of what the focused setting does: the tab bar sliding for Smooth motion, the clock
 *  and weather for Clock and Weather, Home in miniature for Continue Watching. */
final class SettingsPreview extends Part {
    /** The pane is a TV screen in miniature: 16:9. */
    static final float PANE_W=352,PANE_H=PANE_W*9/16;
    /** The tab bar both previews draw: three tabs of TAB_W at the top centre, the pill on one. */
    static final float TAB_W=46,TAB_H=18,TAB_Y=14;
    final FrameLayout pane;String shown;ValueAnimator loop;
    /** Shows the preview for kind (or nothing), crossfading from the last. again rebuilds it (the setting just changed). */
    void show(final String kind,boolean again){
        if(pane==null||(!again&&java.util.Objects.equals(kind,shown)))return;
        if(again&&"cw".equals(kind)&&"cw".equals(shown)&&homeState!=null){homeState.accept(true);return;} // switched: the shelf goes or comes back, no rebuild
        shown=kind;homeState=null;if(loop!=null){loop.cancel();loop=null;}
        for(int i=0;i<pane.getChildCount();i++){final View old=pane.getChildAt(i);old.animate().cancel();
            if(activity.motion())old.animate().alpha(0).setDuration(140).withEndAction(()->pane.removeView(old)).start();else pane.removeView(old);}
        if(kind==null)return;
        View v=kind.equals("motion")?motionPreview():kind.equals("clock")?clockPreview():cwPreview();
        if(v==null)return;
        pane.addView(v,new FrameLayout.LayoutParams(-1,-1));
        if(activity.motion()){v.setAlpha(0);v.setTranslationY(activity.px(6));v.animate().alpha(1).translationY(0).setDuration(260).setStartDelay(60).setInterpolator(activity.ease).start();}
    }
    /** A frame on glass, the shape all the previews share. */
    FrameLayout previewFrame(){FrameLayout f=new FrameLayout(activity);f.setBackground(activity.shape(activity.glass(),22));f.setClipToOutline(true);return f;}
    /** Smooth motion: the tab bar and a page under it, moving Home → Apps → Settings and back. With it on, the pill slides
     *  to the next tab and the page slides out and the next one in, as the real tabs do; off, both simply jump. */
    View motionPreview(){
        FrameLayout f=previewFrame();
        final float tw=TAB_W;
        final View[] labels=new View[3];final View pill=tabBar(f,labels);
        final FrameLayout page=new FrameLayout(activity);f.addView(page,new FrameLayout.LayoutParams(-1,-1));
        final int[] at={0},dir={1};
        // The pages at Home's real proportions, the same scale as the Continue Watching preview: the 960 × 540 screen in the pane.
        final float s=PANE_W/960f,appW=MainActivity.TILE_W*s,appH=appW*9/16,pitch=(MainActivity.TILE_W+MainActivity.TILE_GAP)*s,left=48*s;
        final Runnable fill=()->{
            page.removeAllViews();int i=at[0];
            if(i<2){ // Home without the shelf: the favourites where Home puts them then (196 lower, as the Continue Watching
                     // preview shows when it is off). Apps: two rows of the grid, a row every 118.
                for(int r=0;r<(i==0?1:2);r++)for(int c=0;c<6;c++){View v=new View(activity);v.setBackground(activity.shape(activity.ink(0x2E),12*s));page.addView(v,activity.pos(appW,appH,left+c*pitch,(i==0?208+196:208+r*118)*s));}
            }else{ // Settings: the first rows of the list, where the real list puts them
                final float[] ys={176,264,314,402};
                for(int r=0;r<4;r++){float y=ys[r]*s;View row=new View(activity);row.setBackground(activity.shape(activity.ink(0x1F),14*s));page.addView(row,activity.pos(476*s,44*s,left,y));
                    float lw=(r%2==0?120:90)*s;page.addView(bar(lw,10*s,activity.ink(0x59)),activity.pos(lw,10*s,left+18*s,y+17*s));}
            }
        };
        final Runnable mark=()->markTab(labels,at[0]);
        fill.run();mark.run();
        final Runnable step=()->{
            if(at[0]==2)dir[0]=-1;else if(at[0]==0)dir[0]=1;
            at[0]+=dir[0];final int d=dir[0];final float x=activity.px(at[0]*tw);
            if(!activity.motion()){pill.setTranslationX(x);mark.run();fill.run();page.setAlpha(1);page.setTranslationX(0);return;}
            pill.animate().translationX(x).setDuration(300).setInterpolator(activity.ease).start();
            pill.postDelayed(mark,120);
            page.animate().cancel();
            page.animate().alpha(0).translationX(-d*activity.px(20)).setDuration(140).setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f)).withEndAction(()->{
                fill.run();page.setTranslationX(d*activity.px(24));
                page.animate().alpha(1).translationX(0).setDuration(420).setInterpolator(activity.ease).start();
            }).start();
        };
        loop=ValueAnimator.ofFloat(0,1);loop.setDuration(1400);loop.setRepeatCount(ValueAnimator.INFINITE);
        loop.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationRepeat(Animator a){step.run();}});loop.start();
        return f;
    }
    /** The clock (and the weather beside it) as Home shows them, larger; nothing at all when both are off. */
    View clockPreview(){
        FrameLayout f=previewFrame();
        LinearLayout line=new LinearLayout(activity);line.setGravity(Gravity.CENTER);
        boolean showClock=activity.prefs.getBoolean("clock",true);Weather.Reading r=activity.prefs.getBoolean("weather",true)?Weather.read(activity,activity.prefs):null;
        if(showClock){TextView t=activity.text(activity.clock.getText().toString(),34,activity.ink(0xF2),"sans-serif-medium");t.setLetterSpacing(.01f);line.addView(t);}
        if(r!=null){
            if(showClock){TextView dot=activity.text("·",34,activity.ink(0x80),"sans-serif-medium");LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(-2,-2);dp.leftMargin=dp.rightMargin=activity.px(12);line.addView(dot,dp);}
            Glyph g=new Glyph(activity).kind(Glyph.weather(r.code,r.day)).color(activity.ink(0xF2));line.addView(g,new LinearLayout.LayoutParams(activity.px(36),activity.px(36)));
            TextView t=activity.text(r.temp,34,activity.ink(0xF2),"sans-serif-medium");LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-2,-2);tp.leftMargin=activity.px(8);line.addView(t,tp);
        }
        if(line.getChildCount()==0)return null; // both off: nothing to show, not even the frame
        f.addView(line,new FrameLayout.LayoutParams(-1,-1));
        return f;
    }
    /** Continue Watching: Home in miniature, at its real proportions: the tab bar, the
     *  favourites and, under them, the shelf of five. Off, the shelf goes and the favourites slide down to where Home puts
     *  them without it (the same 196 and the same easing as Home's own lay()). */
    View cwPreview(){
        FrameLayout f=previewFrame();
        final float s=PANE_W/960f,y0=(PANE_H-540*s)/2; // the 960 × 540 screen, scaled into the pane
        final int fill=activity.ink(0x2E),line=activity.ink(0x59),faint=activity.ink(0x40);
        // The tab bar, the same as in the Smooth motion preview, on Home.
        final View[] labels=new View[3];tabBar(f,labels);markTab(labels,0);
        // What moves: the row of favourites.
        final FrameLayout moving=new FrameLayout(activity);moving.setClipChildren(false);f.addView(moving,new FrameLayout.LayoutParams(-1,-1));
        final float tw=MainActivity.TILE_W,tg=MainActivity.TILE_GAP;
        for(int i=0;i<6;i++){View tile=new View(activity);tile.setBackground(activity.shape(fill,12*s));moving.addView(tile,activity.pos(tw*s,tw*9/16*s,(48+i*(tw+tg))*s,y0+208*s));}
        // The shelf: its heading and five cards with their progress and two lines.
        final FrameLayout shelf=new FrameLayout(activity);shelf.setClipChildren(false);f.addView(shelf,new FrameLayout.LayoutParams(-1,-1));
        shelf.addView(bar(120*s,9*s,line),activity.pos(120*s,9*s,49*s,y0+336*s));
        for(int i=0;i<ContinueWatching.SLOTS;i++){
            final float cw=ContinueWatching.CARD_W,ch=cw*9/16,x=(48+i*(cw+ContinueWatching.GAP_X))*s,y=y0+366*s;
            View card=new View(activity);GradientDrawable cs=activity.shape(Color.TRANSPARENT,12*s);cs.setStroke(Math.max(1,activity.px(1.2f)),line);card.setBackground(cs);
            shelf.addView(card,activity.pos(cw*s,ch*s,x,y));
            shelf.addView(bar((cw-20)*s,3*s,activity.ink(0x4D)),activity.pos((cw-20)*s,3*s,x+10*s,y+(ch-10)*s));
            shelf.addView(bar(cw*.7f*s,8*s,faint),activity.pos(cw*.7f*s,8*s,x,y+(ch+12)*s));
            shelf.addView(bar(cw*.5f*s,7*s,fill),activity.pos(cw*.5f*s,7*s,x,y+(ch+28)*s));
        }
        final float down=activity.px(196*s);
        homeState=animate->{
            boolean on=activity.prefs.getBoolean("cw",true);
            moving.animate().cancel();shelf.animate().cancel();
            if(animate&&activity.motion()){
                moving.animate().translationY(on?0:down).setDuration(380).setStartDelay(on?0:60).setInterpolator(activity.ease).start();
                shelf.animate().alpha(on?1:0).setDuration(on?260:160).setStartDelay(on?200:0).setInterpolator(activity.ease).start();
            }else{moving.setTranslationY(on?0:down);shelf.setAlpha(on?1:0);}
        };
        homeState.accept(false);
        return f;
    }
    /** Moves the Continue Watching preview to the setting as it is now (animated: it was just switched). */
    java.util.function.Consumer<Boolean> homeState;
    /** Adds the tab bar to a preview: its glass, the pill (on Home; returned, to slide) and the three labels. */
    View tabBar(FrameLayout f,View[] labels){
        final float bw=3*TAB_W+4,bx=(PANE_W-bw)/2;
        View back=new View(activity);back.setBackground(activity.shape(activity.ink(0x1F),(TAB_H+4)/2));f.addView(back,activity.pos(bw,TAB_H+4,bx,TAB_Y));
        View pill=new View(activity);pill.setBackground(activity.shape(activity.ink(0x40),TAB_H/2));f.addView(pill,activity.pos(TAB_W,TAB_H,bx+2,TAB_Y+2));
        for(int i=0;i<3;i++){float lw=i==2?24:i==1?18:20;labels[i]=bar(lw,4.5f,activity.ink(0x66));f.addView(labels[i],activity.pos(lw,4.5f,bx+2+i*TAB_W+(TAB_W-lw)/2,TAB_Y+2+(TAB_H-4.5f)/2));}
        return pill;
    }
    /** Brightens the label of the tab the pill is on. */
    void markTab(View[] labels,int on){for(int i=0;i<3;i++)labels[i].setBackground(activity.shape(activity.ink(i==on?0xD9:0x66),2.25f));}
    View bar(float w,float h,int color){View v=new View(activity);v.setBackground(activity.shape(color,h/2));return v;}
    SettingsPreview(MainActivity activity){super(activity);pane=new FrameLayout(activity);pane.setClipChildren(false);}
    /** The page is going away: stop the motion preview's loop. */
    void stop(){if(loop!=null){loop.cancel();loop=null;}shown=null;}
}
