package dev.luma.tv;

import android.app.*;
import android.animation.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.view.animation.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/** Settings → Wallpaper: one shelf of pictures. The eight built in, then Bing's picture of the day and the photos that can
 *  be downloaded. Moving across the shelf previews each picture on the whole screen; OK keeps it. A picture that is not on
 *  the TV yet is downloaded when it is chosen (and kept). */
final class WallpaperPicker extends Part {
    final int saved=activity.wallpaperStyle();final String savedOnline=activity.prefs.getString("online","");
    final FrameLayout o;final TextView name;final LinearLayout row;final HorizontalScrollView shelf;final View foot;
    final ArrayList<View> cells=new ArrayList<>();final HashSet<String> shown=new HashSet<>();
    View savedCell;boolean busy;Runnable preview=()->{};
    final Wallpaper.Scene before=activity.wallpaper.snapshot(); // what is on screen now, kept for Back
    WallpaperPicker(MainActivity activity){
        super(activity);
        o=activity.openOverlay(Color.TRANSPARENT);
        activity.overlayCancel=()->{activity.handler.removeCallbacks(preview);activity.previewOnline=null;if(before!=null)activity.wallpaper.restore(before,false);else activity.wallpaper.show(saved);leave();chrome(1);};
        chrome(0);
        foot=new View(activity);foot.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x00000000,0x99000000,0xE6000000}));o.addView(foot,activity.pos(960,260,0,280));
        name=activity.text(activity.wallpaperLabel(),MainActivity.TITLE_SIZE,Color.WHITE,"sans-serif-medium");name.setLetterSpacing(MainActivity.TITLE_TRACKING);name.setShadowLayer(activity.px(10),0,activity.px(1),0x66000000);o.addView(name,activity.pos(700,44,48,338));
        shelf=new HorizontalScrollView(activity);shelf.setHorizontalScrollBarEnabled(false);shelf.setOverScrollMode(View.OVER_SCROLL_NEVER);shelf.setClipToPadding(false);shelf.setClipChildren(false);shelf.setFillViewport(false);
        shelf.setPadding(activity.px(48),activity.px(14),activity.px(48),activity.px(14));
        row=new LinearLayout(activity);row.setClipChildren(false);row.setClipToPadding(false);shelf.addView(row,new FrameLayout.LayoutParams(-2,-2));
        o.addView(shelf,activity.pos(960,88,0,416));
        enter();
        for(int i=0;i<MainActivity.WALLPAPERS.length;i++)add(null,i,MainActivity.WALLPAPERS[i],null,i==0?0:9);
        // A thin line between the wallpapers that come with Luma and the ones from the internet.
        View divider=new View(activity);divider.setBackgroundColor(0x59FFFFFF);
        LinearLayout.LayoutParams dl=new LinearLayout.LayoutParams(Math.max(1,activity.px(1.2f)),activity.px(36));dl.leftMargin=activity.px(10);dl.gravity=Gravity.CENTER_VERTICAL;row.addView(divider,dl);
        add(Wallpapers.BING,-1,"Bing Photo of the Day",null,10);
        for(Wallpapers.Photo p:Wallpapers.onDisk(activity))addPhoto(p);
        final View first=savedCell!=null?savedCell:cells.get(0);
        activity.root.post(first::requestFocus);
        activity.loader.execute(()->{ // what GitHub offers now: new photos join the shelf
            final ArrayList<Wallpapers.Photo> offered=Wallpapers.listing();
            activity.runOnUiThread(()->{if(activity.overlay!=o||activity.isDestroyed())return;for(Wallpapers.Photo p:offered)if(!shown.contains(p.file))addPhoto(p);});
        });
    }
    /** Settings behind the picker: it fades and drifts up a little as the picker rises, and comes back from below when the picker
     *  leaves (a = 0: away, 1: back). */
    void chrome(float a){
        final boolean back=a>0;
        activity.content.animate().cancel();activity.nav().animate().cancel();activity.sceneryShade.animate().cancel();activity.inputsButton.animate().cancel();
        if(!activity.motion()){activity.content.setAlpha(a);activity.content.setTranslationY(0);activity.nav().setAlpha(a);activity.inputsButton.setAlpha(a);activity.sceneryShade.setAlpha(back?1:0);return;}
        if(!back){
            activity.content.animate().alpha(0).translationY(-activity.px(10)).setDuration(220).setStartDelay(0).setInterpolator(activity.ease).start();
            activity.nav().animate().alpha(0).setDuration(200).setStartDelay(0).setInterpolator(activity.ease).start();
            activity.inputsButton.animate().alpha(0).setDuration(200).setStartDelay(0).setInterpolator(activity.ease).start();
            activity.sceneryShade.animate().alpha(0).setDuration(300).setStartDelay(0).setInterpolator(activity.ease).start();
        }else{
            activity.content.setAlpha(0);activity.content.setTranslationY(activity.px(12));activity.sceneryShade.setAlpha(0);
            activity.content.animate().alpha(1).translationY(0).setStartDelay(120).setDuration(400).setInterpolator(activity.ease).start();
            activity.nav().animate().alpha(1).setStartDelay(120).setDuration(300).setInterpolator(activity.ease).start();
            activity.inputsButton.animate().alpha(1).setStartDelay(120).setDuration(300).setInterpolator(activity.ease).start();
            activity.sceneryShade.animate().alpha(1).setStartDelay(60).setDuration(360).setInterpolator(activity.ease).start();
        }
    }
    /** The picker's own entrance: the dark foot fades in, the name rises, and the shelf comes up last and furthest. */
    void enter(){
        if(!activity.motion())return;
        o.animate().cancel();o.setAlpha(1);
        rise(foot,0,0,0,280);rise(name,activity.px(14),60,0,360);rise(shelf,activity.px(36),80,0,440);
    }
    /** The reverse, quicker: everything sinks and fades before the overlay is taken away. */
    void leave(){
        if(!activity.motion())return;
        for(View v:new View[]{name,shelf}){v.animate().cancel();v.animate().alpha(0).translationY(activity.px(16)).setStartDelay(0).setDuration(190).setInterpolator(activity.ease).start();}
        foot.animate().cancel();foot.animate().alpha(0).setStartDelay(0).setDuration(220).start();
    }
    void rise(View v,int from,long delay,int to,long duration){
        v.animate().cancel();v.setAlpha(0);v.setTranslationY(from);
        v.animate().alpha(1).translationY(to).setStartDelay(delay).setDuration(duration).setInterpolator(activity.ease).start();
    }
    void addPhoto(Wallpapers.Photo p){shown.add(p.file);add(p.key(),-1,p.name(),p,9);}
    /** One picture: a built-in wallpaper (index >= 0), Bing, or a downloadable photo. */
    void add(final String key,final int builtIn,final String label,final Wallpapers.Photo photo,int gap){
        final Context c=activity;final int index=cells.size();
        final boolean current=builtIn>=0?(savedOnline.isEmpty()||saved!=MainActivity.ONLINE)&&saved==builtIn:saved==MainActivity.ONLINE&&key.equals(savedOnline);
        final FrameLayout cell=new FrameLayout(c);cell.setFocusable(true);cell.setFocusableInTouchMode(true);cell.setSoundEffectsEnabled(false);cell.setClipToOutline(true);
        cell.setBackground(activity.shape(0xFF101521,12));
        final ImageView img=new ImageView(c);img.setScaleType(ImageView.ScaleType.CENTER_CROP);cell.addView(img,new FrameLayout.LayoutParams(-1,-1));
        final TextView tag=activity.text("",12,0xCCFFFFFF,"sans-serif-medium");tag.setGravity(Gravity.CENTER);tag.setPadding(activity.px(6),0,activity.px(6),0);cell.addView(tag,new FrameLayout.LayoutParams(-1,-1));
        final CharSequence idle=photo==null?twoLines("Bing","Daily"):twoLines(label,"("+String.format(Locale.US,"%.1f",photo.size/1_000_000.0)+" MB)"); // a photo not downloaded yet: its size, in brackets, quieter and smaller than its name
        if(builtIn>=0){img.setImageResource(MainActivity.THUMBS[builtIn]);}
        else{
            final File file=activity.onlineFile(key);
            if(file!=null)activity.loader.execute(()->{Bitmap b=Wallpapers.decode(file,240);if(b!=null)activity.runOnUiThread(()->img.setImageBitmap(b));});
            else tag.setText(idle);
        }
        // Focus reads like it does on the app cards: the card rises a little, a thin white ring breathes around it, and
        // everything else steps back. The wallpaper in use carries a small check.
        cell.setForeground(hairline());
        float rw=1.5f;GradientDrawable rimShape=activity.shape(Color.TRANSPARENT,12-rw/2);rimShape.setStroke(activity.px(rw),0xF2FFFFFF);
        final View rim=new View(c);rim.setBackground(rimShape);rim.setAlpha(0);cell.addView(rim,new FrameLayout.LayoutParams(-1,-1));
        if(current){
            TextView check=activity.text("✓",11,0xFF111827,"sans-serif-medium");check.setGravity(Gravity.CENTER);check.setBackground(activity.shape(0xF2FFFFFF,8));check.setIncludeFontPadding(false);
            cell.addView(check,activity.pos(16,16,100-22,56-22));
        }
        cell.setAlpha(.72f);
        final ObjectAnimator[] pulse=new ObjectAnimator[1];
        cell.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){}public void onViewDetachedFromWindow(View v){if(pulse[0]!=null){pulse[0].cancel();pulse[0]=null;}}});
        cell.setOnFocusChangeListener((v,f)->{
            cell.setElevation(activity.px(f?18:2));cell.animate().cancel();
            float sc=f?1.07f:1,al=f?1:.72f;
            if(activity.motion())cell.animate().scaleX(sc).scaleY(sc).alpha(al).setDuration(280).setInterpolator(activity.ease).start();else{cell.setScaleX(sc);cell.setScaleY(sc);cell.setAlpha(al);}
            if(pulse[0]!=null){pulse[0].cancel();pulse[0]=null;}rim.animate().cancel();
            if(!f){if(activity.motion())rim.animate().alpha(0).setDuration(160).setInterpolator(activity.ease).start();else rim.setAlpha(0);}
            else if(!activity.motion())rim.setAlpha(1);
            else rim.animate().alpha(1).setDuration(220).setInterpolator(activity.ease).withEndAction(()->{
                if(cell.hasFocus()&&pulse[0]==null&&rim.getAlpha()>=.99f){
                    ObjectAnimator a=ObjectAnimator.ofFloat(rim,View.ALPHA,1f,.7f);a.setDuration(1600);a.setRepeatMode(ValueAnimator.REVERSE);a.setRepeatCount(ValueAnimator.INFINITE);
                    a.setInterpolator(new AccelerateDecelerateInterpolator());a.start();pulse[0]=a;}
            }).start();
            if(!f)return;
            shelf.smoothScrollTo(Math.max(0,cell.getLeft()-activity.px(250)),0);
            name.setText(label);activity.navigationSound(index);
            // The picture shows once focus rests on a card, so sweeping across the shelf does not load every picture on the way.
            activity.handler.removeCallbacks(preview);
            // The picker's own wallpaper is kept whole, so moving back onto it shows it at once, with no decoding.
            if(builtIn>=0){activity.previewOnline="";preview=current&&before!=null?()->activity.wallpaper.restore(before,true):()->activity.wallpaper.show(builtIn);activity.handler.postDelayed(preview,activity.motion()?200:0);}
            else if(activity.onlineFile(key)!=null){activity.previewOnline=key;preview=current&&before!=null?()->activity.wallpaper.restore(before,true):()->activity.wallpaper.show(MainActivity.ONLINE);activity.handler.postDelayed(preview,activity.motion()?200:0);}
        });
        cell.setOnClickListener(v->{
            activity.sound();if(busy)return;
            if(builtIn>=0){activity.prefs.edit().putInt("wallpaper",builtIn).remove("online").apply();finish();return;}
            if(activity.onlineFile(key)!=null){activity.prefs.edit().putString("online",key).apply();finish();return;}
            busy=true;tag.setText("Downloading…");
            activity.loader.execute(()->{
                boolean ok=photo!=null?Wallpapers.download(c,photo):Wallpapers.refreshBing(c,activity.prefs,true)||Wallpapers.bingFile(c).isFile();
                activity.runOnUiThread(()->{
                    busy=false;if(activity.isDestroyed()||activity.overlay!=o)return;
                    if(ok){activity.prefs.edit().putString("online",key).apply();finish();}
                    else{tag.setText("Couldn't download");activity.handler.postDelayed(()->tag.setText(idle),2500);}
                });
            });
        });
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(activity.px(100),activity.px(56));if(index>0)lp.leftMargin=activity.px(gap);row.addView(cell,lp);cells.add(cell);
        if(current)savedCell=cell;
    }
    /** A name with a second line that is smaller and muted. */
    CharSequence twoLines(String first,String second){
        android.text.SpannableString t=new android.text.SpannableString(first+"\n"+second);int at=first.length()+1;
        t.setSpan(new android.text.style.RelativeSizeSpan(.92f),at,t.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setSpan(new android.text.style.ForegroundColorSpan(0x73FFFFFF),at,t.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return t;
    }
    GradientDrawable hairline(){GradientDrawable r=activity.shape(Color.TRANSPARENT,12);r.setStroke(Math.max(1,activity.px(.6f)),0x2EFFFFFF);return r;}
    /** A wallpaper was chosen: the picker sinks away while the Settings page, rebuilt with the new name, rises back in. */
    void finish(){
        activity.handler.removeCallbacks(preview);activity.previewOnline=null;activity.overlayCancel=null;activity.wallpaper.release();leave();activity.closeOverlay(false);
        activity.showPage("settings",false);activity.controlsFocus(1); // the wallpaper row
        chrome(1);
    }
}
