package dev.luma.tv;

import android.app.*;
import android.animation.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.view.animation.*;
import android.widget.*;

/** An app on Home or the Apps page: its card, focus ring and name, and how D-pad keys move between cards. */
final class Tile extends FrameLayout {
    final MainActivity activity=(MainActivity)getContext(); // set by the View constructor, before any field below
    final App app;
    final Art art;
    final FrameLayout face;
    final View ring;
    ObjectAnimator pulse;
    final TextView label;
    final int index;
    final TileMotion movement;
    Tile(MainActivity activity,App item,int number) {
        super(activity);app=item;index=number;
        setClipChildren(false);setClipToPadding(false);setFocusable(true);setFocusableInTouchMode(true);setSoundEffectsEnabled(false);
        setContentDescription(app.label+". OK: open. Hold OK: organize app.");
        face=new FrameLayout(activity);GradientDrawable faceBg=activity.shape(app.color,MainActivity.CARD_RADIUS);faceBg.setStroke(Math.max(1,activity.px(.6f)),0x1FFFFFFF);face.setBackground(faceBg);face.setClipToOutline(true);face.setElevation(activity.px(2));face.setCameraDistance(activity.px(900));
        art=new Art(activity,app);face.addView(art,new FrameLayout.LayoutParams(-1,-1));
        // The focus ring: soft white on dark wallpapers, graphite on light ones (white vanishes on a pale card over pale silk). The
        // same width with Smooth motion off: the card still grows, so the ring never carries focus alone. It is a view of its own so blinking
        // only changes its opacity, which costs the GPU nothing.
        float rw=1.5f; // a stroke is drawn inside its path, so the path radius is 16 less half the width: the outer edge is exactly the card's corner
        GradientDrawable rimShape=activity.shape(Color.TRANSPARENT,MainActivity.CARD_RADIUS-rw/2);rimShape.setStroke(activity.px(rw),activity.light?0xE61D1D1F:0xF2FFFFFF);
        ring=new View(activity);ring.setBackground(rimShape);ring.setAlpha(0);face.addView(ring,new FrameLayout.LayoutParams(-1,-1));
        addView(face,activity.pos(MainActivity.TILE_W,76,0,0));
        label=activity.text(app.label,13.5f,activity.ink(0xFF),"sans-serif-medium");label.setGravity(Gravity.CENTER);label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);label.setAlpha(0);activity.shadow(label,6);
        addView(label,activity.pos(160,22,(MainActivity.TILE_W-160)/2f,MainActivity.LABEL_Y));
        if(activity.page.equals("home"))label.setVisibility(GONE); // Home names the focused app above the favourites; the Apps page keeps the name under the card
        movement=new TileMotion(activity,this);
        setOnFocusChangeListener((v,f)-> {
            movement.focus(f);
            face.setElevation(activity.px(f?14:2));ringOn(f);
            label.animate().cancel();if(activity.motion())label.animate().alpha(f?1:0).translationY(f?0:-activity.px(3)).setDuration(f?260:140).setInterpolator(activity.ease).start();else label.setAlpha(f?1:0);
            setTranslationZ(activity.px(f?20:0));
            if(f) {
                activity.selectApp(app);
                if(index<6) activity.scroll.post(()->activity.scroll.smoothScrollTo(0,0));
                else requestRectangleOnScreen(new Rect(-activity.px(12),-activity.px(14),getWidth()+activity.px(12),getHeight()+activity.px(5)),false);
            }
        });
        setOnClickListener(v->activity.launch(app));
        setOnLongClickListener(v->{activity.sound();activity.appMenu(app);return true;});
        setOnKeyListener((v,key,e)-> {
            if(key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER) {
                movement.press(e.getAction()==KeyEvent.ACTION_DOWN);return false;
            }
            if(e.getAction()!=KeyEvent.ACTION_DOWN) return false;
            if(key==KeyEvent.KEYCODE_DPAD_DOWN && index+6>=activity.tiles.size() && activity.page.equals("home") && activity.shelf!=null && activity.shelf.hasCards()){ // the shelf is below the favourites
                int[] l=new int[2];getLocationOnScreen(l);View w=activity.shelf.below(l[0]+getWidth()/2f);if(w!=null){activity.navigationSound(index);w.requestFocus();return true;}
            }
            if(key==KeyEvent.KEYCODE_DPAD_LEFT && index==0 && activity.page.equals("apps")){activity.navigationSound(0);activity.tabs.get(activity.pageTab()).requestFocus();return true;} // left of the first app: the Apps tab
            if(key==KeyEvent.KEYCODE_DPAD_UP && index<6){
                int[] l=new int[2];getLocationOnScreen(l);activity.focusAbove(l[0]+getWidth()/2f);
                return true;}
            int next=-1;
            if(key==KeyEvent.KEYCODE_DPAD_LEFT && index>0) next=index-1; // past a row's first app: the end of the row above
            if(key==KeyEvent.KEYCODE_DPAD_RIGHT && index+1<activity.tiles.size()) next=index+1; // past a row's last app: the start of the next row
            if(key==KeyEvent.KEYCODE_DPAD_DOWN && index+6<activity.tiles.size()) next=index+6;
            if(key==KeyEvent.KEYCODE_DPAD_UP && index>=6) next=index-6;
            if(next>=0){if(e.getRepeatCount()==0 || e.getRepeatCount()%2==0){activity.lastDirectionX=Integer.compare(next%6,index%6);activity.lastDirectionY=Integer.compare(next/6,index/6);activity.navigationSound(next);activity.tiles.get(next).requestFocus();}return true;}
            return key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT || key==KeyEvent.KEYCODE_DPAD_DOWN;
        });
    }
    /** The ring fades in, then breathes slowly between full and 70% (a 1.6 s breath) for as long as the card holds focus. */
    void ringOn(boolean on){
        if(pulse!=null){pulse.cancel();pulse=null;}
        ring.animate().cancel();
        if(on&&android.os.SystemClock.uptimeMillis()<activity.enterUntil){ring.setAlpha(0);return;} // the page is still sliding in: the ring joins when it has settled
        if(!on){if(activity.motion())ring.animate().alpha(0).setDuration(160).setInterpolator(activity.ease).start();else ring.setAlpha(0);return;}
        if(!activity.motion()){ring.setAlpha(1);return;} // no blinking without motion: a steady ring
        ring.animate().alpha(1).setDuration(220).setInterpolator(activity.ease).withEndAction(()->{
            if(hasFocus()&&pulse==null&&ring.getAlpha()>=.99f){
                pulse=ObjectAnimator.ofFloat(ring,View.ALPHA,1f,.7f);pulse.setDuration(1600);pulse.setRepeatMode(ValueAnimator.REVERSE);pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.setInterpolator(new AccelerateDecelerateInterpolator());pulse.start();}
        }).start();
    }
    void ringHold(){if(pulse!=null){pulse.cancel();pulse=null;}ring.animate().cancel();if(hasFocus())ring.setAlpha(1);}
    @Override protected void onDetachedFromWindow(){movement.stop();if(pulse!=null){pulse.cancel();pulse=null;}super.onDetachedFromWindow();}
}
