package dev.luma.tv;

import android.app.*;
import android.animation.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.File;

/** Independent compositor surfaces: the wallpaper, and in front of it the cut-out landscape of the fjord. */
final class Wallpaper extends FrameLayout {
    final MainActivity activity=(MainActivity)getContext(); // set by the View constructor, before any field below
    /** The widest scene picture made: the built-in pictures are 1920 wide (the fjord less). */
    static final int MAX_SCENE_W=1920;
    final HandlerThread surfaceThread=new HandlerThread("Luma scenery",android.os.Process.THREAD_PRIORITY_BACKGROUND);
    final Handler surfaceHandler;
    final SceneLayer sky, terrain;
    final FrameLayout skyTrack;
    Bitmap skySource, terrainSource;
    /** Frees what can be rebuilt: the fjord's source pictures when a photo is shown, and a picture kept for the picker. */
    void trim(){
        if(requestedStyle>=3){skySource=null;terrainSource=null;} // decoded again if the fjord is chosen
        if(activity.overlay==null)release();
    }
    int requestedStyle=-1;String shownOnline="";
    /** The picture changed on disk (a new Bing photo): show it. */
    void reload(){shownOnline="";show(activity.wallpaperStyle());}
    volatile float blend=1;
    ValueAnimator sceneTransition;
    Wallpaper(MainActivity activity) {
        super(activity);
        surfaceThread.start();surfaceHandler=new Handler(surfaceThread.getLooper());
        setClipChildren(false);setClipToPadding(false);
        sky=new SceneLayer(false);terrain=new SceneLayer(true);
        skyTrack=new FrameLayout(activity);skyTrack.setClipChildren(false);skyTrack.setClipToPadding(false);
        skyTrack.addView(sky,new FrameLayout.LayoutParams(-1,-1));
        int margin=activity.px(30);
        int width=getResources().getDisplayMetrics().widthPixels+margin*2;
        int height=getResources().getDisplayMetrics().heightPixels+margin*2;
        // The sky layer starts at the depth its wallpaper needs (a photo fills the screen, the fjord's sky only its top), so its
        // surface is made at the right size and is not left short of the screen on a slow start.
        int depth0=activity.wallpaperStyle()>=3?getResources().getDisplayMetrics().heightPixels+activity.px(60):activity.px(220)+margin;
        FrameLayout.LayoutParams back=new FrameLayout.LayoutParams(width,depth0);
        back.leftMargin=-margin;back.topMargin=-margin;addView(skyTrack,back);
        FrameLayout.LayoutParams front=new FrameLayout.LayoutParams(width,height);
        front.leftMargin=-margin;front.topMargin=-margin;addView(terrain,front);
        update();
    }
    Bitmap compose(Bitmap source,int style,boolean foreground,int width,int height) {
        Bitmap result=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(result);Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        if(!foreground || style==2)c.drawColor(base(style));
        if(source!=null && style!=2) {
            // Shared destination bounds keep the horizon registered; only the terrain has alpha.
            // Normalize almost-opaque generated terrain pixels, preserving antialiased skyline edges.
            // Otherwise a moving sky faintly shines through the mountain interiors.
            if(foreground)paint.setColorFilter(new ColorMatrixColorFilter(new float[]{1,0,0,0,0, 0,1,0,0,0, 0,0,1,0,0, 0,0,0,1.04f,0}));
            c.drawBitmap(source,null,new RectF(0,0,width,height),paint);paint.setColorFilter(null);
            if(foreground)paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
            if(style==1){paint.setColor(0x504B3159);c.drawRect(0,0,width,height,paint);paint.setAlpha(255);}
        }
        if(foreground)paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        if(MainActivity.pale(style)) {
            // A white veil behind the greeting and the favourites keeps dark text crisp on the pale silk.
            paint.setShader(new LinearGradient(0,0,width*.75f,0,new int[]{0x8CF6F6F8,0x33F6F6F8,0x00F6F6F8},new float[]{0,.5f,1},Shader.TileMode.CLAMP));c.drawRect(0,0,width,height,paint);
            paint.setShader(new LinearGradient(0,0,0,height,new int[]{0x00F2F2F5,0x00F2F2F5,0x59F2F2F5},new float[]{0,.55f,1},Shader.TileMode.CLAMP));c.drawRect(0,0,width,height,paint);
        } else {
            // Silver's night picture is neutral graphite: its shading is black, not the blue of the older scenes.
            int tint=style>=MainActivity.SILVER?0x000000:0x080D18;
            paint.setShader(new LinearGradient(0,0,width*.88f,0,new int[]{0xA0000000|tint,0x30000000|tint,tint},new float[]{0,.5f,1},Shader.TileMode.CLAMP));c.drawRect(0,0,width,height,paint);
            paint.setShader(new LinearGradient(0,0,0,height,new int[]{0x40000000|tint,0x08000000|tint,0x88000000|tint,(style>=MainActivity.SILVER?0xC8000000:0xE8000000)|tint},new float[]{0,.3f,.68f,1},Shader.TileMode.CLAMP));c.drawRect(0,0,width,height,paint);
            // Photos from the internet can be bright anywhere: a deeper shade at the top keeps the tab bar and clock readable.
            if(style==MainActivity.ONLINE){paint.setShader(new LinearGradient(0,0,0,height*.3f,new int[]{0xA6000000,0x00000000},null,Shader.TileMode.CLAMP));c.drawRect(0,0,width,height*.3f,paint);}
        }
        return result;
    }
    void update(){show(activity.wallpaperStyle());}
    /** Frees a scene picture that is no longer shown (its memory is also a GPU texture). It is done on the thread that draws,
     *  after any draw in progress, and only if the picture is not in use again. */
    void retire(final Bitmap b){
        if(b==null)return;
        surfaceHandler.post(()->{Bitmap[] keep=pinned;if(keep!=null&&(b==keep[0]||b==keep[1]))return;if(b!=sky.scene&&b!=sky.previous&&b!=terrain.scene&&b!=terrain.previous&&!b.isRecycled())b.recycle();});
    }
    /** Fill under the picture: pale silver, graphite, or the night blue of the original scenes. */
    int base(int style){return MainActivity.pale(style)?0xFFE4E5E8:style>=MainActivity.SILVER?0xFF0B0B0D:0xFF080C14;}
    /** Shows a wallpaper without saving it (the picker previews live). Silver resolves to its day or night picture. */
    void show(final int choice) {
        final int style=activity.variant(choice);
        final String key=style==MainActivity.ONLINE?activity.onlineNow():"";
        if(requestedStyle==style&&key.equals(shownOnline))return;
        requestedStyle=style;shownOnline=key;
        // The scene is built at most 1920 wide (the pictures' own size) and the surfaces stretch it to the screen: on a 4K
        // screen a full-size scene is four times the memory with no more detail in it.
        final int screenW=getResources().getDisplayMetrics().widthPixels,screenH=getResources().getDisplayMetrics().heightPixels;
        final int width=Math.min(screenW,MAX_SCENE_W),height=Math.round(screenH*(width/(float)screenW));
        activity.loader.execute(()-> {
            if(requestedStyle!=style||!key.equals(shownOnline))return; // moved on while this waited: do not decode a picture nobody will see
            Bitmap back,front;
            if(style>=3) {
                // Photographic and rendered wallpapers: one full-height layer, no cut-out terrain.
                BitmapFactory.Options full=new BitmapFactory.Options();full.inPreferredConfig=Bitmap.Config.ARGB_8888;
                File online=style==MainActivity.ONLINE?activity.onlineFile(key):null;
                Bitmap photo=style==MainActivity.ONLINE?(online==null?null:Wallpapers.decode(online,width)):BitmapFactory.decodeResource(getResources(),MainActivity.PHOTOS[Math.min(MainActivity.PHOTOS.length-1,style-3)],full);
                back=compose(photo,style,false,width,height);if(photo!=null)photo.recycle();
                front=Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888);
            } else {
                if(skySource==null) {
                    BitmapFactory.Options rgb=new BitmapFactory.Options();rgb.inPreferredConfig=Bitmap.Config.RGB_565;
                    skySource=BitmapFactory.decodeResource(getResources(),R.drawable.fjord_sky,rgb);
                    terrainSource=BitmapFactory.decodeResource(getResources(),R.drawable.fjord_terrain);
                }
                back=compose(skySource,style,false,width,height);
                front=compose(terrainSource,style,true,width,height);
            }
            activity.runOnUiThread(()->{
                if(activity.isDestroyed() || requestedStyle!=style){back.recycle();front.recycle();return;}
                present(style,key,back,front);
            });
        });
    }
    /** Puts finished scene pictures on screen, crossfading from the ones shown now. UI thread. */
    int presentedStyle=-1;String presentedKey="";
    void present(final int style,final String key,final Bitmap back,final Bitmap front){
        presentedStyle=style;presentedKey=key;
        // Photos and renders have no cut-out terrain: drop its full-screen surface (about 28 MB of buffers).
        terrain.setVisibility(style>=3?View.GONE:View.VISIBLE);
        FrameLayout.LayoutParams track=(FrameLayout.LayoutParams)skyTrack.getLayoutParams();int depth=style>=3?getResources().getDisplayMetrics().heightPixels+activity.px(60):activity.px(220)+activity.px(30);
        if(track.height!=depth){track.height=depth;skyTrack.setLayoutParams(track);}
        if(sceneTransition!=null)sceneTransition.cancel();
        retire(sky.previous);retire(terrain.previous);
        sky.previous=sky.scene;terrain.previous=terrain.scene;sky.scene=back;terrain.scene=front;
        if(sky.previous!=null && activity.motion()) {
            sceneTransition=ValueAnimator.ofFloat(0,1);sceneTransition.setDuration(420);sceneTransition.setInterpolator(activity.ease);
            sceneTransition.addUpdateListener(a->{blend=(float)a.getAnimatedValue();sky.drawSurface();terrain.drawSurface();});
            sceneTransition.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator a){retire(sky.previous);retire(terrain.previous);sky.previous=null;terrain.previous=null;blend=1;sky.drawSurface();terrain.drawSurface();}});
            sceneTransition.start();
        } else {retire(sky.previous);retire(terrain.previous);sky.previous=null;terrain.previous=null;blend=1;sky.drawSurface();terrain.drawSurface();}
    }
    /** The wallpaper on screen, kept whole while the picker previews others, so Back can put it straight back without
     *  decoding it again. The pictures are not freed while it is kept. */
    final class Scene{final int style;final String key;final Bitmap back,front;Scene(int style,String key,Bitmap back,Bitmap front){this.style=style;this.key=key;this.back=back;this.front=front;}}
    volatile Bitmap[] pinned;
    Scene snapshot(){
        Bitmap b=sky.scene,f=terrain.scene;
        if(b==null||b.isRecycled()||f==null||f.isRecycled())return null;
        pinned=new Bitmap[]{b,f};return new Scene(requestedStyle,shownOnline,b,f);
    }
    /** Shows a kept wallpaper again, at once, and lets it go (see keep). With keep it stays kept, for the picker's own wallpaper:
     *  moving back onto it while browsing then costs nothing. If that wallpaper is already what is on screen, nothing is drawn. */
    void restore(Scene scene,boolean keep){
        if(scene==null)return;
        requestedStyle=scene.style;shownOnline=scene.key; // anything still loading for another wallpaper is dropped
        if(!(presentedStyle==scene.style&&scene.key.equals(presentedKey)))present(scene.style,scene.key,scene.back,scene.front);
        if(!keep)release();
    }
    /** The kept wallpaper is not needed any more: its pictures are freed unless they are the ones on screen. */
    void release(){Bitmap[] p=pinned;pinned=null;if(p!=null){retire(p[0]);retire(p[1]);}}
    final class SceneLayer extends SurfaceView implements SurfaceHolder.Callback {
        final boolean foreground;
        volatile Bitmap scene,previous;
        final java.util.concurrent.atomic.AtomicBoolean drawPending=new java.util.concurrent.atomic.AtomicBoolean();
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final RectF bounds=new RectF();
        SceneLayer(boolean front) {
            super(activity);foreground=front;
            if(front){setZOrderMediaOverlay(true);getHolder().setFormat(PixelFormat.TRANSLUCENT);}
            getHolder().addCallback(this);
        }
        @Override public void surfaceCreated(SurfaceHolder holder){drawSurface();}
        @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){drawSurface();}
        @Override public void surfaceDestroyed(SurfaceHolder holder){animate().cancel();}
        void drawSurface() {
            if(!drawPending.compareAndSet(false,true))return;
            surfaceHandler.post(()->{try{drawSurfaceNow();}finally{drawPending.set(false);}});
        }
        void drawSurfaceNow() {
            if(!getHolder().getSurface().isValid())return;
            Canvas c=null;
            try {
                c=getHolder().lockHardwareCanvas();if(c==null)return;
                c.drawColor(foreground && scene!=null?Color.TRANSPARENT:base(requestedStyle),PorterDuff.Mode.SRC);
                // Sky uses a shallow surface, but the same virtual full-scene crop as terrain.
                bounds.set(0,0,c.getWidth(),getResources().getDisplayMetrics().heightPixels+activity.px(60));
                if(previous!=null && blend<1) {
                    paint.setAlpha(Math.round(255*(1-blend)));c.drawBitmap(previous,null,bounds,paint);
                    paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));paint.setAlpha(Math.round(255*blend));
                }
                if(scene!=null) {
                    c.drawBitmap(scene,null,bounds,paint);
                }
                paint.setXfermode(null);paint.setAlpha(255);
            } catch(IllegalStateException|IllegalArgumentException ignored){/* Surface may disappear while the TV sleeps. */}
            finally{if(c!=null)try{getHolder().unlockCanvasAndPost(c);}catch(RuntimeException ignored){}}
        }
    }
}
