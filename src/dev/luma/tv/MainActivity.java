package dev.luma.tv;

import android.app.*;
import android.animation.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.animation.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.io.File;
import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** An offline, remote-first home screen. No network, analytics, or accessibility service. */
public final class MainActivity extends Activity {
    final ExecutorService loader = Executors.newSingleThreadExecutor();
    final Handler handler = new Handler(Looper.getMainLooper());
    final ArrayList<App> apps = new ArrayList<>();
    final ArrayList<View> tabs = new ArrayList<>();
    final ArrayList<Tile> tiles = new ArrayList<>();
    SharedPreferences prefs;
    FrameLayout root, content, hero;
    final ArrayList<Animator> pageAnimations=new ArrayList<>();
    View sceneryShade;
    Wallpaper wallpaper;
    TextView heroTitle, heroDescription, clock;ImageView heroBadge;
    String heroKey="";
    ScrollView scroll;
    LinearLayout rows;
    String page = "home", selectedPackage = "com.google.android.youtube.tv";
    TextView brand;
    /** The wallpaper is pale (Silver by day): text and glyphs turn dark and glass turns white. */
    boolean light;
    Daylight daylight;
    final Runnable daylightTick=this::syncDaylight;
    FrameLayout tabBar;
    /** Continue Watching, under the favourites on Home (null when it is switched off or on another page). */
    ContinueWatching shelf;
    LinearLayout weather;Glyph weatherGlyph;TextView weatherTemp,weatherDot;
    FrameLayout inputsButton;Glyph inputsGlyph;boolean inputsOn;TextView inputsTip;float inputsX;
    /** Installed apps by package, replaced as a whole on each discovery: Continue Watching reads it from its own threads. */
    volatile Map<String,App> appIndex=Collections.emptyMap();
    boolean loaded, loading, started;
    float unit = 1f;
    int bannerW = 320, iconPx = 120;
    int lastDirectionX=1, lastDirectionY=0;
    String heroPackage="";
    final android.view.animation.Interpolator ease = new PathInterpolator(.22f,1f,.36f,1f);
    final android.view.animation.Interpolator spring = t -> {
        if(t>=1)return 1;
        double time=t*.42,frequency=25,damping=.72;
        double damped=frequency*Math.sqrt(1-damping*damping);
        return (float)(1-Math.exp(-damping*frequency*time)*(Math.cos(damped*time)+damping*frequency/damped*Math.sin(damped*time)));
    };
    final Runnable clockTick = new Runnable() {
        public void run() {
            if (!started) return;
            updateClock();
            long now=System.currentTimeMillis();handler.postDelayed(this,60000-now%60000+50); // on the minute, so it never shows the old time for long
        }
    };
    void updateClock(){if(clock!=null)clock.setText(new SimpleDateFormat(android.text.format.DateFormat.is24HourFormat(this)?"HH:mm":"h:mm a",Locale.getDefault()).format(new Date()).toUpperCase(Locale.getDefault()));}
    static final String[] FIRST = {"com.google.android.youtube.tv", "com.netflix.ninja", "com.amazon.amazonvideo.livingroom", "com.disney.disneyplus", "com.spotify.tv.android", "com.google.android.youtube.tvmusic"};

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("luma", MODE_PRIVATE);
        // Everything is laid out on a 960 × 540 grid scaled to the screen (2 px a unit at 1080p, 4 at 4K). The smaller of the
        // two ratios, so a screen that is not 16:9 still fits it all.
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        unit = Math.min(dm.widthPixels / 960f, dm.heightPixels / 540f);
        // App pictures are made at least as large as they are shown: a card zoomed in focus, an icon at 60 (as large as any
        // icon is drawn). Never below the sizes used at 1080p.
        bannerW = Math.max(320, Math.round(TILE_W * ZOOM * unit)); iconPx = Math.max(120, Math.round(60 * unit));
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        daylight=new Daylight(this);
        // 2.2 introduces Silver, light by day and dark after sunset, as the default wallpaper.
        if(!prefs.getBoolean("silver_default",false))prefs.edit().putInt("wallpaper",SILVER).putBoolean("silver_default",true).apply();
        light=pale(variant(wallpaperStyle()));
        createShell();
        discover();
    }

    @Override protected void onResume() {
        super.onResume();
        started = true;if(opening!=null)root.post(()->closeOpening(true));
        handler.removeCallbacks(clockTick);
        handler.post(clockTick);
        if(prefs.getString("online","").equals(Wallpapers.BING))loader.execute(()->{if(Wallpapers.refreshBing(this,prefs,false))runOnUiThread(()->{if(!isDestroyed()&&wallpaper!=null)wallpaper.reload();});}); // a new picture once a day
        if(homeTab){homeTab=false;root.post(()->tabs.get(0).requestFocus());} // Home pressed: the Home tab, not an app
        else if(loaded && page.equals("home"))root.post(this::focusFirst);
        root.post(()->{for(Tile t:tiles)if(t.hasFocus())t.ringOn(true);}); // the ring breathes again after an app // selectedPackage is still the app you opened
        if (loaded) discover();
        // A sunrise or sunset that passed while an app was open switches a moment after Home returns, once that
        // app has given back its GPU memory: switching at once could fail to allocate (EGL_BAD_ALLOC) on this stick.
        handler.removeCallbacks(daylightTick);handler.postDelayed(daylightTick,900);
        if(shelf!=null)shelf.refresh();
        refreshWeather();refreshInputs();
        if(launcherCheck){launcherCheck=false;if(page.equals("settings")&&overlay==null)backToSettings(launcherRow);}
    }
    @Override protected void onPause() {
        super.onPause(); started = false; handler.removeCallbacks(clockTick); handler.removeCallbacks(daylightTick);
        content.animate().cancel();content.setAlpha(1);
        for(Tile tile:tiles){tile.movement.snap();tile.ringHold();}
    }
    @Override protected void onDestroy() { if(wallpaper!=null){wallpaper.surfaceThread.quitSafely();}super.onDestroy(); handler.removeCallbacksAndMessages(null); loader.shutdownNow(); }
    boolean hidden,homeTab; // hidden: an app is in front. (Android pauses Luma briefly when it delivers Home, so "started" cannot tell.)
    @Override protected void onStart(){super.onStart();hidden=false;
        IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_SCREEN_ON);f.addAction(Intent.ACTION_DREAMING_STOPPED);f.addAction(Intent.ACTION_TIME_CHANGED);f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        try{registerReceiver(wake,f);}catch(RuntimeException ignored){}}
    @Override protected void onStop(){hidden=true;try{unregisterReceiver(wake);}catch(RuntimeException ignored){}super.onStop();}
    /** The TV woke, a screensaver ended, or the time or time zone changed: put the right time and weather up at once, not at
     *  the next tick. */
    final BroadcastReceiver wake=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
        updateClock();showWeather();refreshWeather();handler.removeCallbacks(clockTick);if(started)handler.post(clockTick);
        if(Intent.ACTION_TIMEZONE_CHANGED.equals(i.getAction())||Intent.ACTION_TIME_CHANGED.equals(i.getAction())){handler.removeCallbacks(daylightTick);handler.post(daylightTick);}
    }};
    /** Android is short of memory (or Luma has gone to the background): let go of pictures that can be made again, so the GPU
     *  is not left without room. That ran out twice on this box (EGL_BAD_ALLOC). */
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level<TRIM_MEMORY_RUNNING_LOW&&level!=TRIM_MEMORY_UI_HIDDEN)return;
        if(level!=TRIM_MEMORY_UI_HIDDEN)synchronized(ContinueWatching.posters){ContinueWatching.posters.clear();} // posters load again when Home shows them; kept on a plain trip to an app
        if(wallpaper!=null)wallpaper.trim();
        if(level>=TRIM_MEMORY_RUNNING_CRITICAL||level==TRIM_MEMORY_UI_HIDDEN)android.util.Log.i("Luma","trimmed memory, level "+level);
    }
    /** The TV changed its output resolution (Luma handles screen-size changes itself, so it is not restarted for them):
     *  start again at the new scale, pictures and all. */
    @Override public void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        if(Math.abs(Math.min(dm.widthPixels/960f,dm.heightPixels/540f)-unit)>.001f)recreate();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String look=intent.getStringExtra("luma.daylight");
        if(look!=null&&look.matches("day|night|auto")){daylightOverride=look;if(started)syncDaylight();}
        if (intent.hasCategory(Intent.CATEGORY_HOME)){
            // Home: Home, first page, the Home tab highlighted (not an app).
            selectedPackage="";
            if(overlay!=null)closeOverlay(true); // as Back does: a dialog's own undo runs (the picker puts the wallpaper and the bar back)
            homeTab=true;showPage("home",false);tabs.get(0).requestFocus();
        }
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(shelf!=null)shelf.refresh();
    }

    @Override public void dump(String prefix,FileDescriptor fd,PrintWriter writer,String[] args) {
        super.dump(prefix,fd,writer,args);
        if(wallpaper!=null)writer.println(prefix+"Luma wallpaper: style="+wallpaper.requestedStyle+" page="+page);
        if(daylight!=null){long now=System.currentTimeMillis();long[] sun=daylight.times(now);SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US);
            writer.println(prefix+"Luma daylight: zone="+TimeZone.getDefault().getID()+" sunrise="+f.format(new Date(sun[0]))+" sunset="+f.format(new Date(sun[1]))+" day="+daylight.isDay(now)+" next="+f.format(new Date(daylight.nextChange(now)))+" light="+light);}
    }
    int px(float value) { return Math.round(value * unit); }
    boolean motion() { return prefs.getBoolean("motion", true) && ValueAnimator.areAnimatorsEnabled(); }
    /** Sounds are the system's own: they follow the TV's sound-effects setting, and Luma has no switch for them. */
    void sound() { if(root!=null)root.playSoundEffect(SoundEffectConstants.CLICK); }
    void navigationSound(int index) {
        if(root==null)return;
        root.playSoundEffect(lastDirectionY<0?SoundEffectConstants.NAVIGATION_UP:lastDirectionY>0?SoundEffectConstants.NAVIGATION_DOWN:lastDirectionX<0?SoundEffectConstants.NAVIGATION_LEFT:SoundEffectConstants.NAVIGATION_RIGHT);
    }
    /* The type scale, in layout units (2 px each at 1080p). A page title (Home, Apps, Settings, the wallpaper picker) is 36
     *  medium at the font's own spacing (Apple's tracking at this size is +2/1000 em: none), its top at TITLE_Y; the line under it is 14. A section heading (Continue Watching, the Settings
     *  groups) is 14 medium, tracked out a little. A dialog's title is 19 medium at its 18 inset, and its text starts 8 below. */
    static final float TITLE_SIZE=36,TITLE_TRACKING=0f,TITLE_Y=89,SUBTITLE_SIZE=14,HEADING_SIZE=14,HEADING_TRACKING=.01f;
    static final float DIALOG_TITLE_SIZE=19,DIALOG_BODY_SIZE=14,DIALOG_BODY_Y=52;
    /** A dialog's title, at the same place on every dialog: 18 in from the card's top left corner, centred in a 26 line. */
    TextView dialogTitle(FrameLayout card,String title,float cardWidth){
        TextView t=text(title,DIALOG_TITLE_SIZE,ink(0xFF),"sans-serif-medium");t.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(t,pos(cardWidth-36,26,18,18));return t;
    }
    /** Text follows the TV's text size (Settings → Accessibility), up to 130%: beyond that the 10-foot layout, which is
     *  sized to the screen, would cut words off. Layout sizes do not change; only the type does. */
    static float textScale(android.content.Context c){return Math.max(1f,Math.min(1.3f,c.getResources().getConfiguration().fontScale));}
    float textPx(float size){return size*unit*textScale(this);}
    /** How much taller a page title's line is with larger text (0 at the TV's normal size): what is under it moves down by this. */
    float titleGrowth(){return TITLE_SIZE*1.17f*(textScale(this)-1);}
    TextView text(String value, float size, int color, String family) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextColor(color);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textPx(size));
        view.setTypeface(Typeface.create(family, Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }
    FrameLayout.LayoutParams pos(float w, float h, float x, float y) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w < 0 ? (int)w : px(w), h < 0 ? (int)h : px(h));
        lp.leftMargin = px(x); lp.topMargin = px(y); return lp;
    }
    GradientDrawable shape(int color, float radius) {
        GradientDrawable gd = new GradientDrawable(); gd.setColor(color); gd.setCornerRadius(px(radius)); return gd;
    }
    /** Text and glyph colour with the given alpha: near-black on a pale wallpaper, white elsewhere. */
    int ink(int alpha){return (alpha<<24)|(light?0x1D1D1F:0xFFFFFF);}
    /** Unfocused glass: frosted white on a pale wallpaper, a faint white veil on dark ones. */
    int glass(){return light?0x8CFFFFFF:0x1FFFFFFF;}
    void shadow(TextView t,float radius){if(light)t.setShadowLayer(0,0,0,0);else t.setShadowLayer(px(radius),0,px(1),0x55000000);}
    int wallpaperStyle(){return onlineFile(onlineNow())!=null?ONLINE:Math.max(0,Math.min(WALLPAPERS.length-1,prefs.getInt("wallpaper",SILVER)));}
    /** A wallpaper from the internet ("bing" or "pack:<file>") or "" for one of the built-in eight. The picker previews with
     *  previewOnline without saving it. */
    String previewOnline=null;
    String onlineNow(){return previewOnline!=null?previewOnline:prefs.getString("online","");}
    /** The picture on the TV for an online choice, or null when there is none (so the saved built-in wallpaper shows). */
    File onlineFile(String key){
        File f=key.equals(Wallpapers.BING)?Wallpapers.bingFile(this):key.startsWith("pack:")&&Wallpapers.validName(key.substring(5))?new File(Wallpapers.dir(this),key.substring(5)):null;
        return f!=null&&f.isFile()?f:null;
    }
    String wallpaperLabel(){int style=wallpaperStyle();return style==ONLINE?onlineLabel(onlineNow()):WALLPAPERS[style];}
    static String onlineLabel(String key){return key.equals(Wallpapers.BING)?"Bing Photo of the Day":Wallpapers.nameOf(key.replaceFirst("^pack:",""));}
    /** Silver shows its light picture between sunrise and sunset and its dark one at night. */
    int variant(int style){return style==SILVER&&!isDay()?SILVER_NIGHT:style;}
    /** QA: am start -n dev.luma.tv/.MainActivity --es luma.daylight day|night|auto previews either look (not saved). */
    String daylightOverride="auto";
    boolean isDay(){return daylightOverride.equals("auto")?daylight.isDay(System.currentTimeMillis()):daylightOverride.equals("day");}
    static boolean pale(int variant){return variant==SILVER;}
    /** Follows sunrise and sunset: switches Silver's picture and, with it, the colours of the page. */
    void syncDaylight(){
        handler.removeCallbacks(daylightTick);
        if(!started)return;
        long now=System.currentTimeMillis();
        handler.postDelayed(daylightTick,Math.max(30000,Math.min(3600000,daylight.nextChange(now)-now+2000)));
        if(overlay!=null)return; // the wallpaper picker previews freely; the theme follows once it closes
        wallpaper.update();
        boolean next=pale(variant(wallpaperStyle()));
        if(next==light)return;
        if(!motion()){showPage(page,true);return;}
        content.animate().cancel();
        // Not while another app starts: a new page (and its WebView) then competes with it for GPU memory, which
        // ended in EGL_BAD_ALLOC on this stick once. Paused, the colours are left as they are; onResume switches them.
        content.animate().alpha(0).setDuration(220).setInterpolator(ease).withEndAction(()->{if(!started){content.setAlpha(1);return;}showPage(page,true);content.setAlpha(0);content.animate().alpha(1).setDuration(420).setInterpolator(ease).start();}).start();
    }
    /** Colours of the parts that stay across pages: tab bar, clock and the settings scrim. */
    void paintChrome(){
        if(tabBar!=null)tabBar.setBackground(shape(light?0x47FFFFFF:0x1FFFFFFF,40));
        if(clock!=null){clock.setTextColor(ink(0xF2));shadow(clock,6);}
        if(weather!=null){weatherGlyph.color(ink(0xF2));weatherTemp.setTextColor(ink(0xF2));weatherDot.setTextColor(ink(0x80));shadow(weatherTemp,6);shadow(weatherDot,6);}
        paintInputs();
        if(sceneryShade!=null)sceneryShade.setBackgroundColor(light?0x73F2F2F5:0x80000000);
    }

    void createShell() {
        root = new FrameLayout(this); root.setClipChildren(false); root.setClipToPadding(false);
        wallpaper = new Wallpaper(this); root.addView(wallpaper, new FrameLayout.LayoutParams(-1, -1));
        sceneryShade=new View(this);sceneryShade.setBackgroundColor(0x80000000);sceneryShade.setAlpha(0);
        root.addView(sceneryShade,new FrameLayout.LayoutParams(-1,-1));
        content = new FrameLayout(this); content.setClipChildren(false); root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        // No wordmark: the page opens with the greeting, as on tvOS.
        brand = text("luma", 23, Color.WHITE, "sans-serif-medium"); brand.setVisibility(View.GONE);
        root.addView(brand, pos(120, 32, 48, 29));
        LinearLayout navigation = new LinearLayout(this); navigation.setGravity(Gravity.CENTER);
        String[] titles = {"Home", "Apps", "Settings"};
        String[] pages = {"home", "apps", "settings"};
        for (int i=0;i<titles.length;i++) {
            final int index=i;
            TextView tab = text(titles[i], 14, 0xB3FFFFFF, "sans-serif-medium");
            tab.setPadding(px(17), 0, px(17), 0); tab.setGravity(Gravity.CENTER); // centred in its 36, not padded: larger text has room
            tab.setFocusable(true); tab.setFocusableInTouchMode(true); tab.setSoundEffectsEnabled(false);
            tab.setOnClickListener(v -> { sound(); switchPage(pages[index], true); });
            // One pill slides between tabs; leaving the bar it settles, translucent, on the current page.
            tab.setOnFocusChangeListener((v, focus) -> {
                if(focus){ moveTabIndicator(true); tabSwitch(pages[index],index); if(page.equals("home"))setHero("tabs","",""); } // the page follows focus: no OK needed; on Home the title clears, as nothing on the page is focused
                else tab.post(()->{ if(focusedTab()<0) moveTabIndicator(true); });
            });
            tab.setOnKeyListener((v,key,e) -> {
                if (e.getAction()==KeyEvent.ACTION_DOWN && key==KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!page.equals(pages[index])) switchPage(pages[index], true); else if(page.equals("settings"))controlsFocus(0);else focusFirst();
                    return true;
                }
                return false;
            });
            tabs.add(tab); navigation.addView(tab, new LinearLayout.LayoutParams(-2, px(36)));
        }
        FrameLayout bar = new FrameLayout(this); bar.setClipChildren(false); tabBar=bar;
        tabIndicatorShape = shape(0x24FFFFFF, 36); tabIndicator = new View(this); tabIndicator.setBackground(tabIndicatorShape);
        bar.addView(tabIndicator, new FrameLayout.LayoutParams(0, px(36), Gravity.CENTER_VERTICAL));
        bar.addView(navigation, new FrameLayout.LayoutParams(-2, -1));
        bar.setPadding(px(2),px(2),px(2),px(2)); bar.setBackground(shape(0x1FFFFFFF,40)); // equal inset all round: the pill sits concentric in the bar
        root.addView(bar, pos(-2, 40, 0, 26));
        bar.post(()->{ bar.setTranslationX((getResources().getDisplayMetrics().widthPixels-bar.getWidth())/2f); moveTabIndicator(false); });
        clock = text("", 18, 0xF2FFFFFF, "sans-serif-medium"); clock.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL); clock.setLetterSpacing(.01f);
        root.addView(clock, pos(130, 36, 798, 28));
        // The weather under the clock: the city and the degrees, nothing else.
        weather=new LinearLayout(this);weather.setOrientation(LinearLayout.HORIZONTAL);weather.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);weather.setVisibility(View.GONE);
        // "·" first, then the icon and the degrees as one unit: 12:46 AM · ☁ 15°
        weatherDot=text("·",18,0x80FFFFFF,"sans-serif-medium");LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(-2,-2);dp.leftMargin=dp.rightMargin=px(7);weather.addView(weatherDot,dp);
        weatherGlyph=new Glyph(this).kind("partly");weather.addView(weatherGlyph,new LinearLayout.LayoutParams(px(20),px(20)));
        weatherTemp=text("",18,0xF2FFFFFF,"sans-serif-medium");weatherTemp.setLetterSpacing(.01f);LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-2,-2);tp.leftMargin=px(5);weather.addView(weatherTemp,tp);
        root.addView(weather,pos(130,36,798,28)); // the same row as the clock, at the right edge; the clock moves left to make room
        // Inputs: an icon at the left of the tab bar, shown only on a TV that has inputs (a stick has none).
        inputsButton=new FrameLayout(this);inputsButton.setSoundEffectsEnabled(false);inputsButton.setFocusableInTouchMode(true);
        inputsGlyph=new Glyph(this).kind("hdmi");inputsButton.addView(inputsGlyph,pos(20,20,10,10));
        inputsButton.setOnFocusChangeListener((v,f)->{paintInputs();showInputsTip(f);});
        inputsButton.setOnClickListener(v->{sound();showInputsTip(false);inputsMenu();});
        inputsButton.setOnKeyListener((v,key,e)->{
            if(e.getAction()==KeyEvent.ACTION_DOWN&&key==KeyEvent.KEYCODE_DPAD_DOWN){if(page.equals("settings"))controlsFocus(0);else focusFirst();return true;}
            return key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_UP; // nothing beyond it
        });
        root.addView(inputsButton,pos(40,40,0,26));
        // The icon's name, shown under it while it has focus.
        inputsTip=text("Inputs",12.5f,Color.WHITE,"sans-serif-medium");inputsTip.setGravity(Gravity.CENTER);inputsTip.setPadding(px(11),px(5),px(11),px(5));
        inputsTip.setBackground(shape(0xE61C1C1E,14));inputsTip.setAlpha(0);inputsTip.setVisibility(View.GONE);inputsTip.setIncludeFontPadding(false);
        root.addView(inputsTip,new FrameLayout.LayoutParams(-2,-2));
        bar.post(()->{inputsX=bar.getLeft()+bar.getTranslationX()-px(6)-px(40);inputsButton.setTranslationX(inputsX);});
        paintChrome();
        refreshInputs();
        setContentView(root);
        showPage("home", false);
        refreshWeather();
    }

    void discover() {
        if (loading) return;
        loading=true;
        loader.execute(() -> {
            ArrayList<App> found = new ArrayList<>();
            HashSet<String> seen = new HashSet<>();
            PackageManager pm = getPackageManager();
            final Map<String,App> known = appIndex; // pictures decoded last time: decoding them again costs about 4 MB of garbage for 16 apps
            final HashSet<String> hiddenDefaults = new HashSet<>(Arrays.asList(HIDDEN_APPS));
            for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                Intent query = new Intent(Intent.ACTION_MAIN).addCategory(category);
                for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                    String pkg=info.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || hiddenDefaults.contains(pkg) || !seen.add(pkg)) continue;
                    if (pm.getLaunchIntentForPackage(pkg)==null && pm.getLeanbackLaunchIntentForPackage(pkg)==null) continue;
                    long updated;try{updated=pm.getPackageInfo(pkg,0).lastUpdateTime;}catch(PackageManager.NameNotFoundException gone){continue;}
                    App old=known.get(pkg);
                    if (old!=null && old.updated==updated) {found.add(old);continue;} // unchanged since the last look: keep it, pictures and all
                    try {
                        App app = new App(); app.pkg=pkg; app.updated=updated;
                        app.label=info.loadLabel(pm).toString();
                        Drawable icon=sharp(pm,info,info.getIconResource(),iconPx*160/48);
                        app.icon=bitmap(icon!=null?icon:info.loadIcon(pm), iconPx, iconPx);
                        app.color=colorFor(pkg);
                        int bannerId=info.activityInfo.banner!=0?info.activityInfo.banner:info.activityInfo.applicationInfo.banner; // the TV activity's own banner first
                        Drawable banner=sharp(pm,info,bannerId,bannerW);
                        if (banner==null) banner=info.activityInfo.loadBanner(pm);
                        if (banner!=null) app.banner=bitmap(banner, bannerW, bannerW*9/16);
                        found.add(app);
                    } catch (RuntimeException ignored) { /* A package can disappear during an update. */ }
                }
            }
            Collections.sort(found, (a,b)->a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                loading=false;
                boolean changed = !loaded || found.size()!=apps.size();
                if (!changed) for (int i=0;i<found.size();i++) if (!found.get(i).pkg.equals(apps.get(i).pkg)) { changed=true; break; }
                if (changed) { apps.clear(); apps.addAll(found); sharing=null; HashMap<String,App> index=new HashMap<>(); for(App a:found) index.put(a.pkg,a); appIndex=index; loaded=true; showPage(page, true); }
            });
        });
    }

    /** An app's picture at the density that has enough pixels for its size here. Android otherwise hands over the
     *  version for the TV's own density, and on some TVs that is the 160 × 90 banner (and an 80 px icon) even when the app
     *  ships a 640 × 360 one, so the card showed it stretched twice over. density is the one at which the picture's size
     *  in dp comes out as the pixels needed (a banner is 160 dp wide, an icon 48); 320 to 640. Null if it cannot be read. */
    Drawable sharp(PackageManager pm,ResolveInfo info,int id,int density){
        if(id==0)return null;
        try{return pm.getResourcesForApplication(info.activityInfo.applicationInfo).getDrawableForDensity(id,Math.max(320,Math.min(640,density)),null);}
        catch(PackageManager.NameNotFoundException|RuntimeException e){return null;}
    }
    Bitmap bitmap(Drawable drawable, int w, int h) {
        Bitmap bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(bitmap); drawable.setBounds(0,0,w,h); drawable.draw(c); return bitmap;
    }
    ArrayList<String> order() {
        ArrayList<String> ids=new ArrayList<>();
        String saved=prefs.getString("order", "");
        if (!saved.isEmpty()) ids.addAll(Arrays.asList(saved.split(",")));
        for (String pkg:FIRST) if (!ids.contains(pkg)) ids.add(pkg);
        for (App app:apps) if (!ids.contains(app.pkg)) ids.add(app.pkg);
        return ids;
    }
    /** The Apps page lists every app that is not hidden, A to Z; Home lists the apps you use most first (the first six show),
     *  with the saved order, then FIRST, breaking ties and filling the places of a new TV. */
    ArrayList<App> visibleApps(boolean all) {
        ArrayList<App> result=new ArrayList<>();
        Set<String> hidden=prefs.getStringSet("hidden", Collections.emptySet());
        if(all){for(App app:apps)if(!hidden.contains(app.pkg))result.add(app);return result;} // the Apps page: every app that is not hidden, A to Z (apps is sorted by name when discovered)
        for (String id:order()) for (App app:apps) if (app.pkg.equals(id) && (all || !hidden.contains(id))) result.add(app);
        if(!all){final JSONObject u=usage();final long now=System.currentTimeMillis();final ArrayList<App> base=new ArrayList<>(result);
            Collections.sort(result,(a,b)->{int c=Double.compare(score(u,b.pkg,now),score(u,a.pkg,now));return c!=0?c:Integer.compare(base.indexOf(a),base.indexOf(b));});}
        return result;
    }

    void showPage(String next, boolean focus) {
        String previous=page;switchGen++;
        if(!next.equals(previous))selectedPackage=""; // arriving on a page from another one: its first app, not the one picked on the last
        boolean transition=loaded && !previous.equals(next) && motion();
        for(Animator animation:pageAnimations)animation.cancel();pageAnimations.clear();
        for(Tile tile:tiles) tile.movement.stop();
        content.animate().cancel();content.setAlpha(1);content.setTranslationX(0);content.setTranslationY(0);leaving=false;
        if(settingsPreview!=null){settingsPreview.stop();settingsPreview=null;} // the previews belong to the Settings page
        content.removeAllViews();shelf=null;content.setTag(null);
        page=next;heroPackage="";tiles.clear();
        light=pale(variant(wallpaperStyle()));paintChrome();
        clock.setVisibility(prefs.getBoolean("clock", true) ? View.VISIBLE : View.GONE);
        showWeather();
        moveTabIndicator(transition);
        wallpaper.update();
        sceneryShade.animate().cancel();
        // The Settings shade fades in and out with the page change instead of switching on at once.
        float shade=page.equals("settings")?1:0;
        if(motion()&&!previous.equals(next))sceneryShade.animate().alpha(shade).setDuration(320).setInterpolator(ease).start();else sceneryShade.setAlpha(shade);
        if (page.equals("settings")) { settings(focus); animatePage(previous,transition); return; }
        boolean home=page.equals("home");
        hero=new FrameLayout(this){@Override public boolean hasOverlappingRendering(){return false;}};
        heroTitle=text(home ? "" : "All Apps", TITLE_SIZE, ink(0xFF), "sans-serif-medium");
        heroTitle.setLetterSpacing(TITLE_TRACKING); heroTitle.setSingleLine(true); heroTitle.setEllipsize(android.text.TextUtils.TruncateAt.END); shadow(heroTitle,10);
        hero.addView(heroTitle,pos(Math.min(860,(home?392:860)*textScale(this)),54+titleGrowth(),0,13)); // 13 down: the title sits close over the line under it
        heroDescription=text(home ? "" : "Everything on this TV", SUBTITLE_SIZE, ink(0xB3), "sans-serif");
        heroDescription.setSingleLine(true); heroDescription.setEllipsize(android.text.TextUtils.TruncateAt.END); shadow(heroDescription,8); heroDescription.setGravity(Gravity.CENTER_VERTICAL); hero.addView(heroDescription,pos(860,24+titleGrowth()*.3f,1,60+titleGrowth())); // the line and the icon share one centre: 72
        // The app a video belongs to, as its small icon at the start of the line.
        heroBadge=new ImageView(this);heroBadge.setScaleType(ImageView.ScaleType.FIT_CENTER);heroBadge.setVisibility(View.GONE);heroBadge.setClipToOutline(true);
        heroBadge.setOutlineProvider(new ViewOutlineProvider(){@Override public void getOutline(View v,Outline out){out.setRoundRect(0,0,v.getWidth(),v.getHeight(),px(5));}});
        hero.addView(heroBadge,pos(16,16,1,64+titleGrowth()+titleGrowth()*.15f));
        // The app name sits just above the favourites. With Continue Watching the favourites move up to make room under them.
        final boolean withShelf=home&&prefs.getBoolean("cw",true);
        content.addView(hero,pos(864,88+titleGrowth()*1.3f,48,TITLE_Y-13)); // the same title and line on Home and Apps
        heroKey="";
        if(withShelf){
            shelf=new ContinueWatching(this,shelfHost);shelf.setActive(started);
            content.addView(shelf,pos(ContinueWatching.WIDTH,ContinueWatching.HEIGHT,48,SHELF_Y));
        }
        scroll=new ScrollView(this); scroll.setFillViewport(false); scroll.setClipChildren(false); scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false); scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rows=new LinearLayout(this); rows.setOrientation(LinearLayout.VERTICAL); rows.setClipChildren(false); rows.setClipToPadding(false);
        rows.setPadding(px(48),px(home?16:8),px(48),px(30)); // the first row of apps at 208 on both pages
        scroll.addView(rows,new ScrollView.LayoutParams(-1,-2));
        content.addView(scroll,pos(960, home ? 150 : 330,0,home ? 388 : 200));
        if(home)lay(withShelf,false);
        ArrayList<App> list=visibleApps(!home);
        if (!loaded) {
            // The row's shape at once, while the apps are read: six quiet cards where the apps will be.
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
            for(int i=0;i<6;i++){View ghost=new View(this);ghost.setBackground(shape(ink(0x14),CARD_RADIUS));ghost.setAlpha(1f-i*.1f);
                LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(px(TILE_W),px(76));if(i>0)gp.leftMargin=px(TILE_GAP);row.addView(ghost,gp);}
            rows.addView(row,new LinearLayout.LayoutParams(-1,px(ROW)));
        } else if (list.isEmpty()) {
            rows.addView(text("Your home is empty. Find your apps in the Apps tab.",15,ink(0xBB),"sans-serif"));
        } else {
            int count=home ? Math.min(6,list.size()) : list.size();
            for (int start=0;start<count;start+=6) {
                LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false); row.setClipToPadding(false); row.setGravity(Gravity.TOP);
                for (int i=start;i<Math.min(start+6,count);i++) {
                    App app=list.get(i); Tile tile=new Tile(this,app,i);
                    LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(px(TILE_W),px(108));
                    if (i>start) tp.leftMargin=px(TILE_GAP);
                    row.addView(tile,tp); tiles.add(tile);
                }
                rows.addView(row,new LinearLayout.LayoutParams(-1,px(ROW)));
            }
        }
        if (focus) root.post(this::focusFirst);
        animatePage(previous,transition);
    }

    String switchTo;boolean switchFocus,leaving;int switchGen;
    final Runnable tabFollow=new Runnable(){public void run(){int f=focusedTab();String[] pages={"home","apps","settings"};if(f>=0&&!pages[f].equals(page))switchPage(pages[f],false);}};
    /** Focus arrived on a tab: show its page once focus rests there, so sweeping across the bar builds only the last one. */
    void tabSwitch(String next,int index){handler.removeCallbacks(tabFollow);if(!next.equals(page))handler.postDelayed(tabFollow,motion()?110:0);}
    /** Changes page: the old one slides and fades away against the direction of travel, then the new one glides in. */
    void switchPage(String next,boolean focus){
        handler.removeCallbacks(tabFollow);
        if(next.equals(page)&&switchTo==null)return;
        switchTo=next;switchFocus|=focus;
        if(!motion()||!loaded||content.getChildCount()==0){commitSwitch();return;}
        if(leaving)return; // already leaving: it commits the latest target
        final int gen=++switchGen;
        float direction=pageIndex(next)>=pageIndex(page)?1:-1;
        content.animate().cancel();leaving=true;
        content.animate().alpha(0).translationX(-direction*px(40)).setDuration(140).setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f)).withLayer()
            .withEndAction(()->{if(gen==switchGen)commitSwitch();}).start();
    }
    void commitSwitch(){String next=switchTo;boolean focus=switchFocus;switchTo=null;switchFocus=false;switchGen++;if(next!=null)showPage(next,focus);}
    int pageIndex(String name){return name.equals("home")?0:name.equals("apps")?1:2;}

    /** Until this time a page is sliding in; the focus ring waits, so it does not flicker over cards that are still moving. */
    long enterUntil;
    final Runnable ringAfterEntrance=()->{for(Tile t:tiles)if(t.hasFocus())t.ringOn(true);};
    /** Slides land on whole pixels at every step. Text drawn at a fractional offset has each letter rounded on its own, so the
     *  spacing shifts a little at the very end, when the slide reaches an exact position. */
    static final TypeEvaluator<Float> WHOLE_PIXELS=(fraction,from,to)->(float)Math.round(from+(to-from)*fraction);
    void animatePage(String previous,boolean transition) {
        if(!transition){ // without Smooth motion a new page fades in quickly instead of jumping: no movement, just a soft change
            if(loaded&&!previous.equals(page)){content.setAlpha(0);content.animate().alpha(1).setDuration(120).start();}
            return;}
        int before=previous.equals("home")?0:previous.equals("apps")?1:2;
        int after=page.equals("home")?0:page.equals("apps")?1:2;
        float direction=after>=before?1:-1;
        // Animate real element bounds rather than blending two full-screen textures.
        // This preserves the soft page entrance within a small TV chip's fill-rate budget.
        ArrayList<View> entering=new ArrayList<>();
        for(int i=0;i<content.getChildCount();i++)if(!(content.getChildAt(i) instanceof ScrollView)&&!"scroll-frame".equals(content.getChildAt(i).getTag()))entering.add(content.getChildAt(i));
        if(page.equals("settings")) {
            // every item of the list in order, the group titles as well as the rows, so they arrive together
            if(settingsList!=null)for(int i=0;i<settingsList.getChildCount();i++){View v=settingsList.getChildAt(i);if(v.getVisibility()!=View.GONE)entering.add(v);}
        } else {
            for(int i=0;i<rows.getChildCount();i++)if(rows.getChildAt(i) instanceof TextView)entering.add(rows.getChildAt(i));
            entering.addAll(tiles);
        }
        enterUntil=android.os.SystemClock.uptimeMillis()+500;handler.removeCallbacks(ringAfterEntrance);handler.postDelayed(ringAfterEntrance,520);
        for(int i=0;i<entering.size();i++) {
            View view=entering.get(i);float offset=px(48)*direction;
            view.setAlpha(0);view.setTranslationX(offset);
            ObjectAnimator fade=ObjectAnimator.ofFloat(view,View.ALPHA,0,1);fade.setDuration(320);
            ObjectAnimator slide=ObjectAnimator.ofFloat(view,View.TRANSLATION_X,offset,0);slide.setEvaluator(WHOLE_PIXELS);slide.setDuration(360);
            AnimatorSet set=new AnimatorSet();set.playTogether(fade,slide);set.setInterpolator(ease);set.setStartDelay(Math.min(i,7)*16); // the page settles in about half a second: it is done often
            pageAnimations.add(set);set.start();
        }
    }

    void focusFirst() {
        for (Tile tile:tiles) if (tile.app.pkg.equals(selectedPackage)) { tile.requestFocus(); return; }
        if (!tiles.isEmpty()) tiles.get(0).requestFocus();
    }
    void focusAbove(float x){
        tabs.get(pageTab()).requestFocus();
    }
    Tile nearestTile(float x){
        Tile best=null;float d=Float.MAX_VALUE;int[] l=new int[2];
        for(Tile t:tiles){if(t.index>=6)break;t.getLocationOnScreen(l);float e=Math.abs(l[0]+t.getWidth()/2f-x);if(e<d){d=e;best=t;}}
        if(best!=null){lastDirectionY=1;lastDirectionX=0;}
        return best;
    }
    /** What the Continue Watching shelf needs from the launcher: sizes, colours, sounds, the hero line and app details. */
    final ContinueWatching.Host shelfHost=new ContinueWatching.Host(){
        public float unit(){return unit;}
        public boolean light(){return light;}
        public boolean motion(){return MainActivity.this.motion();}
        public void step(int index){navigationSound(index);}
        public void open(){sound();}
        public void hero(String key,String title,String detail,String pkg){setHero(key,title,detail,pkg);}
        public View down(float x){return nearestTile(x);}
        public App app(String pkg){return appIndex.get(pkg);}
        public View art(String pkg){App a=appIndex.get(pkg);return a==null?null:new Art(MainActivity.this,a);}
        public void launch(String pkg){App a=appIndex.get(pkg);if(a!=null)MainActivity.this.launch(a);else Toast.makeText(MainActivity.this,"This app is not installed.",Toast.LENGTH_SHORT).show();}
        public boolean appsReady(){return loaded;}
        public void start(Intent intent){try{startActivity(intent);overridePendingTransition(0,0);}catch(RuntimeException e){Toast.makeText(MainActivity.this,"This can't be opened on this TV.",Toast.LENGTH_SHORT).show();}}
        public SharedPreferences prefs(){return prefs;}
        public Activity activity(){return MainActivity.this;}
    };
    /** Home with or without the shelf: the favourites sit high with it, and the app name above them; without it they come down
     *  to the middle of the screen. */
    void lay(boolean withShelf,boolean animate){
        if(!page.equals("home")||scroll==null||hero==null)return;
        float lift=withShelf?-px(APPS_LIFT):0,heroDown=withShelf?0:px(196);
        scroll.animate().cancel();hero.animate().cancel();
        if(animate&&motion()){scroll.animate().translationY(lift).setDuration(380).setInterpolator(ease).start();hero.animate().translationY(heroDown).setDuration(380).setInterpolator(ease).start();}
        else{scroll.setTranslationY(lift);hero.setTranslationY(heroDown);}
    }
    static final float SHELF_Y=332;
    static final float APPS_LIFT=196; // with Continue Watching the favourites sit at the top and the shelf below them
    /** Use is scored per app: each open adds 1, and a score halves every two weeks, so Home follows what you watch now. */
    static final double HALF_LIFE_MS=14*24*3600*1000.0;
    JSONObject usage(){try{return new JSONObject(prefs.getString("usage","{}"));}catch(JSONException e){return new JSONObject();}}
    double score(JSONObject usage,String pkg,long now){JSONArray a=usage.optJSONArray(pkg);return a==null?0:a.optDouble(0)*Math.pow(.5,(now-a.optLong(1))/HALF_LIFE_MS);}
    void count(String pkg){
        long now=System.currentTimeMillis();JSONObject u=usage();
        try{u.put(pkg,new JSONArray().put(score(u,pkg,now)+1).put(now));}catch(JSONException ignored){}
        prefs.edit().putString("usage",u.toString()).apply();
    }
    void remember(String pkg){count(pkg);}
    /** The line under the hero title, as pieces: what the video is (episode), then how much is left, with the app's icon in
     *  front. Pieces are separated by a quiet dot; the time left is the brightest. A line with no pieces shows the app's name. */
    CharSequence heroLine(String detail,App source){
        String text=detail==null||detail.isEmpty()?(source!=null?source.label:""):detail;
        android.text.SpannableStringBuilder out=new android.text.SpannableStringBuilder();
        String[] parts=text.split(" · ");
        for(int i=0;i<parts.length;i++){
            if(i>0){int at=out.length();out.append("  ·  ");out.setSpan(new android.text.style.ForegroundColorSpan(ink(0x66)),at,out.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);}
            int at=out.length();out.append(parts[i]);
            out.setSpan(new android.text.style.ForegroundColorSpan(ink(0xB3)),at,out.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); // the whole line muted, time left included
        }
        return out;
    }
    void setHero(String key,String title,String detail){setHero(key,title,detail,null);}
    /** Cross-fades the hero to a new title and line; pkg names the app the line is about (its icon leads the line). */
    void setHero(String key,String title,String detail,String pkg){
        if(heroTitle==null||key.equals(heroKey))return;heroKey=key;
        final App source=pkg==null?null:appIndex.get(pkg);
        final boolean badge=source!=null&&source.icon!=null;
        final CharSequence line=page.equals("home")&&(detail!=null&&!detail.isEmpty()||badge)?heroLine(detail,source):detail;
        final TextView t=heroTitle,d=heroDescription;t.animate().cancel();d.animate().cancel();heroBadge.animate().cancel();
        Runnable apply=()->{
            t.setText(title);d.setText(line);
            heroBadge.setVisibility(badge?View.VISIBLE:View.GONE);if(badge)heroBadge.setImageBitmap(source.icon);
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)d.getLayoutParams();lp.leftMargin=px(badge?23:1);d.setLayoutParams(lp);
        };
        if(!motion()){apply.run();t.setAlpha(1);d.setAlpha(1);heroBadge.setAlpha(1f);heroBadge.setTranslationY(0);t.setTranslationY(0);d.setTranslationY(0);return;}
        t.animate().alpha(0).translationY(-px(4)).setDuration(90).withEndAction(()->{
            if(heroTitle!=t||!heroKey.equals(key))return;
            apply.run();t.setTranslationY(px(8));d.setTranslationY(px(5));d.setAlpha(0);heroBadge.setAlpha(0f);heroBadge.setTranslationY(px(5));
            t.animate().alpha(1).translationY(0).setDuration(300).setInterpolator(ease).start();
            d.animate().alpha(1).translationY(0).setDuration(360).setStartDelay(30).setInterpolator(ease).start();
            heroBadge.animate().alpha(1f).translationY(0).setDuration(360).setStartDelay(30).setInterpolator(ease).start();
        }).start();
        d.animate().alpha(0).setDuration(90).start();heroBadge.animate().alpha(0f).setDuration(90).setStartDelay(0).start();
    }
    void selectApp(App app) {
        selectedPackage=app.pkg;
        if(heroTitle==null || !page.equals("home")) return;
        setHero(app.pkg,app.label,"");
    }

    void launch(App app) {
        if(opening!=null)return;
        try {
            Intent intent=getPackageManager().getLeanbackLaunchIntentForPackage(app.pkg);
            if (intent==null) intent=getPackageManager().getLaunchIntentForPackage(app.pkg);
            if (intent==null) throw new ActivityNotFoundException();
            sound();selectedPackage=app.pkg;
            Tile from=null;for(Tile t:tiles)if(t.app.pkg.equals(app.pkg)&&t.isAttachedToWindow()&&t.face.getWidth()>0){from=t;break;}
            if(from!=null&&motion()&&started){expand(from,app,intent);return;}
            startActivity(intent,handoff());remember(app.pkg);
        } catch (RuntimeException error) { failedToOpen(); }
    }
    void failedToOpen(){closeOpening(false);Toast.makeText(this,"Could not open this app. It may be updating.",Toast.LENGTH_SHORT).show();discover();}
    /** The app fades in while Luma holds still beneath it, so nothing blanks between the card and the app. */
    Bundle handoff(){return ActivityOptions.makeCustomAnimation(this,R.anim.app_enter,R.anim.app_hold).toBundle();}
    Zoom opening;
    void expand(Tile tile,App app,Intent intent){
        final Zoom zoom=opening=new Zoom(this,tile,app);final boolean[] launched=new boolean[1];
        ValueAnimator grow=ValueAnimator.ofFloat(0,1);grow.setDuration(460);grow.setInterpolator(ease);
        grow.addUpdateListener(a->{
            float f=(float)a.getAnimatedValue();zoom.apply(f);
            if(f>=.25f&&!launched[0]){launched[0]=true; // early: the app starts while the card grows, so its own start-up hides behind the zoom
                try{startActivity(intent,handoff());remember(app.pkg);}catch(RuntimeException e){a.cancel();failedToOpen();}}
        });
        grow.start();
        handler.postDelayed(()->{if(opening==zoom&&MainActivity.this.started)closeOpening(false);},3000); // the app never took over: show Home again
    }
    /** The colour an app is known by: the saturated hue that covers most of its picture, weighted by how vivid and bright
     *  it is, so a red logo on a white banner gives red (a plain average would give pink). Whites, greys, blacks and
     *  transparent pixels are ignored; a picture with no colour at all keeps the fallback. */
    int prominent(Bitmap source,int fallback){
        if(source==null)return fallback;
        try{
            Bitmap small=Bitmap.createScaledBitmap(source,48,27,true);int[] px=new int[48*27];small.getPixels(px,0,48,0,0,48,27);
            double[] weight=new double[12],red=new double[12],green=new double[12],blue=new double[12];float[] hsv=new float[3];
            for(int c:px){
                if(Color.alpha(c)<200)continue;Color.colorToHSV(c,hsv);if(hsv[1]<.28f||hsv[2]<.22f)continue;
                double w=hsv[1]*hsv[2];int bucket=((int)(hsv[0]/30))%12;
                weight[bucket]+=w;red[bucket]+=Color.red(c)*w;green[bucket]+=Color.green(c)*w;blue[bucket]+=Color.blue(c)*w;
            }
            int best=0;for(int i=1;i<12;i++)if(weight[i]>weight[best])best=i;
            if(weight[best]<=0)return fallback;
            return Color.rgb((int)(red[best]/weight[best]),(int)(green[best]/weight[best]),(int)(blue[best]/weight[best]));
        }catch(RuntimeException e){return fallback;}
    }
    Tile tileOf(String pkg){for(Tile t:tiles)if(t.app.pkg.equals(pkg)&&t.isAttachedToWindow()&&t.face.getWidth()>0)return t;return null;}
    void fadeOut(final View v){v.animate().cancel();v.animate().alpha(0).setDuration(220).setInterpolator(ease).withEndAction(()->root.removeView(v)).start();}
    /** Home is back in front. The card holds one beat while Home draws and focus settles on the tile you left, then
     *  shrinks onto it with the same ease-out as opening, as the tile's picture fades in; if that tile is not on screen
     *  it just fades away. */
    void closeOpening(final boolean shrink){
        final Zoom zoom=opening;if(zoom==null)return;opening=null;
        zoom.cover.animate().cancel();
        if(!shrink||!motion()||tileOf(zoom.pkg)==null){zoom.shade(true);fadeOut(zoom.cover);return;}
        zoom.closing=true;
        root.postDelayed(()->{
            Tile target=tileOf(zoom.pkg);if(target==null){fadeOut(zoom.cover);return;}
            zoom.aim(target,false);
            ValueAnimator back=ValueAnimator.ofFloat(1,0);back.setDuration(460);back.setInterpolator(ease);
            back.addUpdateListener(a->zoom.apply((float)a.getAnimatedValue()));
            back.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator animation){zoom.shade(true);root.removeView(zoom.cover);}});
            back.start();
        },90);
    }

    /* ---------- overlays: menus, notices and the wallpaper picker (no stock dialogs) ---------- */
    View nav(){return (View)tabs.get(0).getParent().getParent();}
    View tabIndicator;GradientDrawable tabIndicatorShape;ValueAnimator tabMove;int tabColor=0x24FFFFFF;
    final java.util.concurrent.atomic.AtomicBoolean weatherLoading=new java.util.concurrent.atomic.AtomicBoolean();
    /** The line under the clock, from the last reading (or hidden when it is off or there is none yet). */
    void showWeather(){
        if(weather==null)return;
        Weather.Reading r=prefs.getBoolean("weather",true)?Weather.read(this,prefs):null;
        if(r!=null){weatherGlyph.kind(Glyph.weather(r.code,r.day));weatherTemp.setText(r.temp);}
        weather.setVisibility(r==null?View.GONE:View.VISIBLE);
        // The clock steps left by the width of the weather (its dot included), so they read as one line: 12:35 AM · ☾ 17°.
        float shift=0;
        if(r!=null){weather.measure(View.MeasureSpec.UNSPECIFIED,View.MeasureSpec.UNSPECIFIED);shift=-weather.getMeasuredWidth();}
        clock.animate().cancel();clock.setTranslationX(shift);
    }
    /** Reads the temperature again when the last reading is half an hour old. */
    void refreshWeather(){
        if(!prefs.getBoolean("weather",true)||!Weather.stale(this,prefs)||!weatherLoading.compareAndSet(false,true))return;
        Io.POOL.execute(()->{try{if(Weather.refresh(getApplicationContext(),prefs))runOnUiThread(()->{if(!isDestroyed())showWeather();});}finally{weatherLoading.set(false);}});
    }
    void refreshInputs(){
        if(inputsButton==null)return;
        boolean on;try{on=!Inputs.list(this).isEmpty();}catch(RuntimeException e){on=false;}
        inputsOn=on;inputsButton.setContentDescription("Inputs");
        inputsButton.setVisibility(on?View.VISIBLE:View.GONE);inputsButton.setFocusable(on); // gone, it takes no focus either
        if(!on&&inputsButton.hasFocus())tabs.get(pageTab()).requestFocus();
        paintInputs();
    }
    /** The inputs button follows the tab bar's look: glass at rest, the pill's fill when it has focus. */
    void paintInputs(){
        if(inputsButton==null)return;
        boolean f=inputsButton.hasFocus();
        inputsButton.setBackground(shape(f?(light?0xFF1D1D1F:0xFAFFFFFF):(light?0x47FFFFFF:0x1FFFFFFF),40));
        inputsGlyph.color(f?(light?Color.WHITE:0xFF1D1D1F):ink(0xF2));
        inputsButton.setElevation(px(f?6:0));
    }
    /** The icon's label under it, centred, only while the icon has focus. */
    void showInputsTip(boolean show){
        if(inputsTip==null)return;
        inputsTip.animate().cancel();
        if(!show){
            if(motion())inputsTip.animate().alpha(0).setDuration(140).withEndAction(()->inputsTip.setVisibility(View.GONE)).start();else{inputsTip.setAlpha(0);inputsTip.setVisibility(View.GONE);}
            return;
        }
        inputsTip.setVisibility(View.VISIBLE);
        inputsTip.measure(View.MeasureSpec.UNSPECIFIED,View.MeasureSpec.UNSPECIFIED);
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)inputsTip.getLayoutParams();lp.topMargin=px(26+40+8);lp.leftMargin=0;inputsTip.setLayoutParams(lp);
        inputsTip.setTranslationX(Math.max(px(8),inputsX+px(20)-inputsTip.getMeasuredWidth()/2f));
        if(motion()){inputsTip.setTranslationY(-px(4));inputsTip.animate().alpha(1).translationY(0).setDuration(220).setInterpolator(ease).start();}else{inputsTip.setAlpha(1);inputsTip.setTranslationY(0);}
    }
    void inputsMenu(){
        final ArrayList<Inputs.Input> list=Inputs.list(this);if(list.isEmpty())return;
        String[] names=new String[list.size()];for(int i=0;i<names.length;i++)names[i]=Inputs.describe(list.get(i));
        menu("Inputs",names,-1,choice->Inputs.open(this,list.get(choice)));
        overlayReturn=tabs.get(pageTab()); // closing the list lands on the tab bar's current tab, not on the icon
    }
    int focusedTab(){for(int i=0;i<tabs.size();i++)if(tabs.get(i).hasFocus())return i;return -1;}
    int pageTab(){return page.equals("apps")?1:page.equals("settings")?2:0;}
    /** Slides the tab pill under the focused tab (white), or the current page's tab (glass) when focus is elsewhere. */
    void moveTabIndicator(boolean animate){
        if(tabIndicator==null||tabs.isEmpty())return;
        int focused=focusedTab(),index=focused>=0?focused:pageTab();View target=tabs.get(index),row=(View)target.getParent();
        if(target.getWidth()==0){target.post(()->moveTabIndicator(false));return;}
        final float fromX=tabIndicator.getTranslationX(),toX=row.getLeft()+target.getLeft()-((View)row.getParent()).getPaddingLeft();
        final int fromW=tabIndicator.getLayoutParams().width,toW=target.getWidth(),fromColor=tabColor,toColor=focused>=0?(light?0xFF1D1D1F:0xF5FFFFFF):(light?0xE6FFFFFF:0x24FFFFFF);
        final int[] fromText=new int[tabs.size()],toText=new int[tabs.size()];
        for(int i=0;i<tabs.size();i++){fromText[i]=((TextView)tabs.get(i)).getCurrentTextColor();toText[i]=i==focused?(light?Color.WHITE:0xFF17202B):ink(focused<0&&i==pageTab()?0xFF:0xA6); // the current page's tab is brighter only when focus is off the bar: while the pill moves, the page has not followed yet, and that tab would stay white for a moment
            // Only the tab the pill arrives on is blended. Every other label goes straight to its resting colour: blending the pill's
            // dark text to translucent white (or catching a blend half way, when you move on quickly) passes through bright white.
            if(i!=focused)fromText[i]=toText[i];}
        if(tabMove!=null)tabMove.cancel();
        ArgbEvaluator argb=new ArgbEvaluator();
        ValueAnimator.AnimatorUpdateListener step=a->{float f=(float)a.getAnimatedValue();
            tabIndicator.setTranslationX(fromX+(toX-fromX)*f);ViewGroup.LayoutParams lp=tabIndicator.getLayoutParams();lp.width=Math.round(fromW+(toW-fromW)*f);tabIndicator.setLayoutParams(lp);
            tabColor=(int)argb.evaluate(Math.max(0,Math.min(1,f)),fromColor,toColor);tabIndicatorShape.setColor(tabColor);
            float t=tabMove==null||tabMove.getDuration()==0?1:ease.getInterpolation(Math.min(1,tabMove.getCurrentPlayTime()/240f)); // labels cross-fade together with the pill, from the first frame
            for(int i=0;i<tabs.size();i++)((TextView)tabs.get(i)).setTextColor((int)argb.evaluate(t,fromText[i],toText[i]));};
        tabMove=ValueAnimator.ofFloat(0,1);tabMove.addUpdateListener(step);
        if(!animate||!motion()||fromW==0){tabMove.setDuration(0);}else{tabMove.setDuration(300);tabMove.setInterpolator(ease);}
        tabMove.start();
    }
    FrameLayout overlay;View overlayReturn;Runnable overlayCancel;
    void closeOverlay(boolean cancelled){
        if(overlay==null)return;final FrameLayout o=overlay;overlay=null;Runnable c=overlayCancel;overlayCancel=null;if(cancelled&&c!=null)c.run();
        trapFocus(false);
        // A fade's end action is skipped when the animation is cancelled, which left the picker stuck over Home:
        // the closing overlay takes no focus, and is removed on a timer, not by the animation.
        o.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);o.animate().cancel();
        if(motion()){o.animate().alpha(0).setDuration(180).start();root.postDelayed(()->root.removeView(o),200);}else root.removeView(o);
        if(overlayReturn!=null){
            final View r=overlayReturn;overlayReturn=null;
            // While the dialog was open the list behind it took no focus, and giving it back lets Android hand focus to the list's
            // first row and scroll there. Keep the list where it was and put focus back on the row that opened the dialog.
            final ScrollView sv=settingsScroll;final int y=sv!=null?sv.getScrollY():0;
            root.post(()->{
                if(sv!=null&&r.getParent()!=null&&r.getParent().getParent()==sv){if(settingsGlide!=null)settingsGlide.cancel();sv.scrollTo(0,y);}
                r.requestFocus();
            });
        }
    }
    void trapFocus(boolean on){int mode=on?ViewGroup.FOCUS_BLOCK_DESCENDANTS:ViewGroup.FOCUS_BEFORE_DESCENDANTS;content.setDescendantFocusability(mode);((ViewGroup)nav()).setDescendantFocusability(mode);if(inputsButton!=null)inputsButton.setFocusable(!on&&inputsOn);} // the inputs icon is part of the bar
    FrameLayout openOverlay(int scrim){
        // One overlay replacing another (About → Support) keeps the original place to return to.
        View back=overlay!=null?overlayReturn:getCurrentFocus();overlayReturn=null;closeOverlay(false);overlayReturn=back;
        trapFocus(true); // the page and tabs behind a dialog take no focus while it is open
        overlay=new FrameLayout(this);overlay.setBackgroundColor(scrim);overlay.setClipChildren(false);overlay.setTranslationZ(px(120));
        root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        if(motion()){overlay.setAlpha(0);overlay.animate().alpha(1).setDuration(220).setInterpolator(ease).start();}
        return overlay;
    }
    /** A centred glass menu. pick receives the chosen index. */
    void menu(String title,String[] items,int checked,java.util.function.IntConsumer pick){
        final float W=360,PAD=18,HEAD=62,ROW=44,GAP=6;final float listH=listHeight(items.length,7,ROW,GAP);
        FrameLayout card=settingsOverlay(W,HEAD+listH+PAD);
        dialogTitle(card,title,W);
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);list.setClipChildren(false);
        dialogList(card,list,W,PAD,HEAD,listH);
        View first=null;
        for(int i=0;i<items.length;i++){
            final int index=i;
            FrameLayout row=settingsRow(items[i],i,false,i==checked,()->{closeOverlay(false);pick.accept(index);});
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,px(ROW));if(i<items.length-1)rp.bottomMargin=px(GAP);list.addView(row,rp);
            if(i==Math.max(0,checked)||first==null&&i==0)first=row;
        }
        final View focus=first;root.post(()->{if(focus!=null)focus.requestFocus();});
    }
    /** Full-screen wallpaper picker: moving between thumbnails previews each wallpaper live. */
    void wallpaperPicker(){new WallpaperPicker(this);}

    /** Apps Luma never lists, on Home or on the Apps page: the TV's own launchers and its Android settings (Luma has its
     *  own TV settings row). One list for all of them; apps you hide yourself (hold OK → Hide) are kept apart. */
    static final String[] HIDDEN_APPS={"com.google.android.tvlauncher","com.google.android.apps.tv.launcherx","com.google.android.leanbacklauncher","com.android.tv.settings","com.android.settings"};

    Intent homeIntent(){return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);}
    static final class Launcher{String pkg,cls,label;boolean disabled,current;}
    /** Every home app on the TV, switched off ones included, with the one Home opens now marked. The TV's setup and fallback
     *  screens are left out. */
    ArrayList<Launcher> launchers(){
        PackageManager pm=getPackageManager();ArrayList<Launcher> out=new ArrayList<>();HashSet<String> seen=new HashSet<>();
        ResolveInfo def=pm.resolveActivity(homeIntent(),PackageManager.MATCH_DEFAULT_ONLY);String now=def!=null&&def.activityInfo!=null?def.activityInfo.packageName:"";
        // Set-up wizards also answer Home (to run first), and so do Android's own fallbacks: neither is a launcher.
        int flags=PackageManager.MATCH_DISABLED_COMPONENTS|PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS;
        HashSet<String> setup=new HashSet<>();
        for(Intent w:new Intent[]{new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.SETUP_WIZARD"),new Intent("android.intent.action.DEVICE_INITIALIZATION_WIZARD")})
            for(ResolveInfo r:pm.queryIntentActivities(w,flags))setup.add(r.activityInfo.packageName);
        for(ResolveInfo r:pm.queryIntentActivities(homeIntent(),flags)){
            String pkg=r.activityInfo.packageName;
            if(pkg.equals("android")||r.priority<0||setup.contains(pkg)||pkg.equals("com.android.tv.settings")||pkg.contains("setupwraith")||pkg.contains("provision")||!seen.add(pkg))continue;
            Launcher l=new Launcher();l.pkg=pkg;l.cls=r.activityInfo.name;l.label=pkg.equals(getPackageName())?"Luma":r.loadLabel(pm).toString();
            try{int st=pm.getApplicationEnabledSetting(pkg);l.disabled=!r.activityInfo.applicationInfo.enabled||st==PackageManager.COMPONENT_ENABLED_STATE_DISABLED||st==PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;}catch(IllegalArgumentException e){l.disabled=true;}
            l.current=pkg.equals(now);out.add(l);
        }
        Collections.sort(out,(x,y)->x.disabled!=y.disabled?(x.disabled?1:-1):x.pkg.equals(getPackageName())?-1:y.pkg.equals(getPackageName())?1:x.label.compareToIgnoreCase(y.label));
        return out;
    }
    /** The height of a dialog list of count rows: all of them up to max, and beyond that max - 1 rows and half of the next, so
     *  that a list that goes on shows it does, and the fade at its edge falls on a half row, never on a whole one. */
    static float listHeight(int count,int max,float row,float gap){return count<=max?Math.max(1,count)*(row+gap)-gap:(max-.5f)*(row+gap);}
    /** The scrolling list of a dialog. Rows that scroll past its top or bottom are cut off there, not drawn over the title or
     *  outside the card; a margin at each side holds a focused row's growth and shadow, which the cut would otherwise trim.
     *  Moving focus scrolls only as far as needed to show the row with a strip of the next one beside it, as a sign that the
     *  list goes on. A narrow fade in the card's colour softens that strip, and is as strong as the scroll has gone from the
     *  end of the list, so it needs no animation of its own. */
    void dialogList(FrameLayout card,final LinearLayout rows,float width,float pad,float top,float height){
        final float MX=14,PEEK=24,FADE=12;
        ScrollView sv=new ScrollView(this){
            // The stock scroll puts the focused row flush with the edge, with nothing to show what lies beyond it.
            @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect){return 0;}
            @Override public void requestChildFocus(View child,View focused){
                super.requestChildFocus(child,focused);
                View row=focused;while(row!=null&&row.getParent()!=rows)row=row.getParent() instanceof View?(View)row.getParent():null;
                int view=getHeight();
                if(row==null||view<=0)return; // not laid out yet: the list starts at the top
                int peek=px(PEEK),y=getScrollY(),to=y;
                if(row.getTop()-peek<y)to=row.getTop()-peek;else if(row.getBottom()+peek>y+view)to=row.getBottom()+peek-view;
                to=Math.max(0,Math.min(Math.max(0,rows.getHeight()-view),to));
                if(to==y)return;
                if(motion())smoothScrollTo(0,to);else scrollTo(0,to);
            }
        };
        sv.setVerticalScrollBarEnabled(false);sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // The list's own children must not be cut at its width: a focused row grows and casts its shadow past its edges.
        sv.setClipChildren(false);sv.setClipToPadding(false);sv.setPadding(px(MX),0,px(MX),0);sv.addView(rows);
        // A view is cut at its own edges only when its parent clips its children, and the card's own parent does not (the
        // focus lift needs that), so the list sits in a plain frame that does.
        FrameLayout frame=new FrameLayout(this);frame.setClipChildren(true);frame.addView(sv,new FrameLayout.LayoutParams(-1,-1));
        final int bg=light?0xFFF2F2F7:0xFF1C1C1E,clear=bg&0x00FFFFFF,edge=px(FADE);
        final View above=new View(this),below=new View(this);
        above.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{bg,clear}));
        below.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,new int[]{bg,clear}));
        above.setAlpha(0);
        FrameLayout.LayoutParams bp=new FrameLayout.LayoutParams(-1,edge);bp.gravity=Gravity.BOTTOM;
        frame.addView(above,new FrameLayout.LayoutParams(-1,edge));frame.addView(below,bp);
        final int[] end={0}; // how far the list can scroll, kept from its last layout
        final java.util.function.IntConsumer fade=y->{above.setAlpha(Math.min(1f,y/(float)edge));below.setAlpha(Math.min(1f,Math.max(0,end[0]-y)/(float)edge));};
        sv.setOnScrollChangeListener((v,x,y,ox,oy)->fade.accept(y));
        sv.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{end[0]=Math.max(0,rows.getHeight()-v.getHeight());fade.accept(v.getScrollY());});
        card.addView(frame,pos(width-pad*2+MX*2,height,pad-MX,top));
    }
    String launcherLabel(){for(Launcher l:launchers())if(l.current)return l.label;return "None";}
    /** Settings → Default launcher: every launcher on the TV. The one Home opens is ticked; a switched-off one is shown dimmed and
     *  cannot be chosen. Choosing Luma asks Android to make it the home app; choosing another opens Android's own Home app
     *  setting, since only Android can hand Home to another app. */
    void homeScreen(){
        final ArrayList<Launcher> list=launchers();
        final float W=380,PAD=18,HEAD=62,ROW=44,GAP=6;final float listH=listHeight(list.size(),7,ROW,GAP);
        FrameLayout card=settingsOverlay(W,HEAD+listH+PAD);
        dialogTitle(card,"Default launcher",W);
        LinearLayout rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);rows.setClipChildren(false);
        dialogList(card,rows,W,PAD,HEAD,listH);
        View first=null;
        for(int i=0;i<list.size();i++){
            final Launcher l=list.get(i);
            FrameLayout row=settingsRow(l.label,i,false,l.current,()->{closeOverlay(false);chooseLauncher(l);});
            if(l.disabled){
                row.setFocusable(false);
                // The row fades, but not the word that says why: faded twice it read at about 2.4:1.
                for(int c=0;c<row.getChildCount();c++)row.getChildAt(c).setAlpha(.45f);if(row.getBackground()!=null)row.getBackground().mutate().setAlpha(115);
                TextView off=text("Disabled",14,ink(0x99),"sans-serif");off.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);row.addView(off,pos(120,44,W-PAD*2-18-120,0));
            }
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,px(ROW));if(i<list.size()-1)rp.bottomMargin=px(GAP);rows.addView(row,rp);
            if(!l.disabled&&(first==null||l.current))first=row;
        }
        final View focus=first;root.post(()->{if(focus!=null)focus.requestFocus();});
    }
    boolean launcherCheck; // Android's Home app page is open: Settings shows the new choice when Luma comes back
    void chooseLauncher(Launcher l){
        if(l.current||l.disabled)return;
        // Android 10 and later ask with their own dialog (the home role); Android 9 has no RoleManager and opens the
        // home app page of its settings instead.
        if(l.pkg.equals(getPackageName())&&android.os.Build.VERSION.SDK_INT>=29){
            android.app.role.RoleManager rm=(android.app.role.RoleManager)getSystemService(Context.ROLE_SERVICE);
            if(rm!=null&&rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)){try{startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME),9);return;}catch(RuntimeException ignored){}}
        }
        try{startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));launcherCheck=true;}catch(RuntimeException ignored){}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){super.onActivityResult(code,result,data);if(code==9&&page.equals("settings"))backToSettings(launcherRow);}
    /** Overlay scrim and card: the Settings page's shade and 22 corner, on a solid card, since Home is still behind it. */
    FrameLayout settingsOverlay(float width,float height){
        FrameLayout o=openOverlay(light?0xB3F2F2F5:0xB3000000);
        FrameLayout card=new FrameLayout(this);card.setBackground(shape(light?0xFFF2F2F7:0xFF1C1C1E,22));card.setClipChildren(false); // an opaque card: Home is not to show through it
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(px(width),px(height));lp.gravity=Gravity.CENTER;o.addView(card,lp);
        if(motion()){card.setScaleX(.96f);card.setScaleY(.96f);card.animate().scaleX(1).scaleY(1).setDuration(360).setInterpolator(spring).start();}
        return card;
    }
    /** A row copied from Settings (option()): 44 high, a soft card; focused it is white with dark text, grows 2% on the
     *  spring and lifts; the name is 15 medium at 18 in. */
    FrameLayout settingsRow(String label,final int navIndex,boolean center,final Runnable action){return settingsRow(label,navIndex,center,false,action);}
    FrameLayout settingsRow(String label,final int navIndex,boolean center,final boolean checked,final Runnable action){
        final FrameLayout row=new FrameLayout(this);row.setFocusable(true);row.setFocusableInTouchMode(true);row.setSoundEffectsEnabled(false);
        final TextView name=text(label,15,Color.WHITE,"sans-serif-medium");if(center)name.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams np=new FrameLayout.LayoutParams(-1,px(20));np.topMargin=px(12);np.leftMargin=px(18);np.rightMargin=px(checked?44:18);row.addView(name,np);
        final TextView mark=checked?text("✓",15,Color.WHITE,"sans-serif-medium"):null;
        if(mark!=null){mark.setGravity(Gravity.RIGHT);FrameLayout.LayoutParams mp=new FrameLayout.LayoutParams(px(24),px(20));mp.gravity=Gravity.TOP|Gravity.RIGHT;mp.topMargin=px(12);mp.rightMargin=px(18);row.addView(mark,mp);}
        final Runnable paint=()->{boolean f=row.hasFocus();row.setBackground(shape(f?0xFAFFFFFF:light?0x8CFFFFFF:0x14FFFFFF,14));name.setTextColor(f?0xFF111827:ink(0xFF));if(mark!=null)mark.setTextColor(f?0xFF111827:ink(0xFF));};
        paint.run();
        row.setOnFocusChangeListener((v,f)->{paint.run();row.animate().cancel();if(motion())row.animate().scaleX(f?1.02f:1).scaleY(f?1.02f:1).setDuration(300).setInterpolator(spring).start();else{row.setScaleX(f?1.02f:1);row.setScaleY(f?1.02f:1);}row.setElevation(px(f?10:0));if(f)navigationSound(navIndex);});
        row.setOnClickListener(v->{sound();action.run();});
        row.setTag(name);return row;
    }
    /** Hold OK on an app: Open, Hide (or Unhide), App info, as rows in the Settings look on the Settings card. */
    HashMap<String,int[]> tilePositions(){HashMap<String,int[]> m=new HashMap<>();for(Tile t:tiles){int[] l=new int[2];t.getLocationInWindow(l);m.put(t.app.pkg,l);}return m;}
    /** After the tiles are rebuilt: each one starts where it was and glides to its new place, a new one fades in. */
    void glide(final HashMap<String,int[]> before){
        if(!motion())return;
        final ViewTreeObserver.OnPreDrawListener[] once=new ViewTreeObserver.OnPreDrawListener[1];
        once[0]=()->{
            root.getViewTreeObserver().removeOnPreDrawListener(once[0]);
            for(Tile t:tiles){
                int[] now=new int[2];t.getLocationInWindow(now);int[] was=before.get(t.app.pkg);
                if(was==null){t.setAlpha(0);t.animate().alpha(1).setDuration(260).setInterpolator(ease).start();continue;}
                if(was[0]==now[0]&&was[1]==now[1])continue;
                t.setTranslationX(was[0]-now[0]);t.setTranslationY(was[1]-now[1]);
                t.animate().translationX(0).translationY(0).setDuration(380).setInterpolator(ease).start();
            }
            return true;};
        root.getViewTreeObserver().addOnPreDrawListener(once[0]);
    }
    void appMenu(final App app) {
        final Set<String> hidden=new HashSet<>(prefs.getStringSet("hidden",Collections.emptySet()));
        final boolean off=hidden.contains(app.pkg);
        final String[] labels={"Open", off ? "Unhide" : "Hide", "App info"};
        final float W=360,PAD=18,HEAD=76,ROW=44,GAP=6;
        FrameLayout card=settingsOverlay(W,HEAD+labels.length*(ROW+GAP)+PAD-GAP);
        ImageView icon=new ImageView(this);icon.setImageBitmap(app.icon);icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setOutlineProvider(new ViewOutlineProvider(){@Override public void getOutline(View v,Outline out){out.setRoundRect(0,0,v.getWidth(),v.getHeight(),px(9));}});icon.setClipToOutline(true);
        card.addView(icon,pos(40,40,PAD,PAD));
        TextView name=text(app.label,DIALOG_TITLE_SIZE,ink(0xFF),"sans-serif-medium");name.setSingleLine(true);name.setEllipsize(android.text.TextUtils.TruncateAt.END);name.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(name,pos(W-PAD*2-52,40,PAD+52,PAD));
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);list.setClipChildren(false);list.setClipToPadding(false);
        card.addView(list,pos(W-PAD*2,labels.length*(ROW+GAP)-GAP,PAD,HEAD));
        View first=null;
        for(int i=0;i<labels.length;i++){
            final int index=i;
            FrameLayout row=settingsRow(labels[i],index,false,()->{
                closeOverlay(false);
                if(index==0){launch(app);return;}
                if(index==2){startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+app.pkg)));return;}
                final HashMap<String,int[]> before=tilePositions();
                final Tile gone=off?null:tileOf(app.pkg);
                if(gone!=null){ // the app after it takes the focus, or the one before when it was the last
                    int at=tiles.indexOf(gone);selectedPackage=tiles.get(at+1<tiles.size()?at+1:Math.max(0,at-1)).app.pkg;}
                else selectedPackage=app.pkg;
                Runnable apply=()->{
                    if(off)hidden.remove(app.pkg);else hidden.add(app.pkg);
                    prefs.edit().putStringSet("hidden",hidden).apply();
                    showPage(page,true);glide(before);
                };
                if(gone!=null&&motion())gone.animate().alpha(0).scaleX(.8f).scaleY(.8f).setDuration(200).setInterpolator(ease).withEndAction(apply).start(); // it shrinks away, then the rest close the gap
                else apply.run();
            });
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,px(ROW));if(i<labels.length-1)rp.bottomMargin=px(GAP);list.addView(row,rp);
            if(first==null)first=row;
        }
        final View focus=first;root.post(()->{if(focus!=null)focus.requestFocus();});
    }
    /** Settings → Hidden apps: the apps hidden with Hide. OK on one unhides it; Reset unhides them all. Hidden apps never
     *  leave the Apps page. Rows are the Settings rows, with a value and chevron at the right as in Settings. */
    Set<String> hiddenAtOpen;
    void hiddenApps(){
        final Set<String> hidden=prefs.getStringSet("hidden",Collections.emptySet());
        if(hiddenAtOpen==null)hiddenAtOpen=new HashSet<>(hidden); // the list as Settings showed it
        final ArrayList<App> list=new ArrayList<>();for(App a:apps)if(hidden.contains(a.pkg))list.add(a);
        final String sub=list.isEmpty()?"Hold OK on an app to hide it.":null; // the rows say "Unhide" themselves
        // Back closes it: there is no Done. With nothing hidden, the card holds the title and one centred line.
        final float W=400,PAD=18,HEAD=62,ROW=44,GAP=6,EMPTY=64;final int shown=list.size();
        float listH=shown==0?0:listHeight(shown,7,ROW,GAP); // as the other dialogs: seven rows, then a half row; Reset stays below the list
        FrameLayout card=settingsOverlay(W,list.isEmpty()?HEAD+EMPTY+PAD:HEAD+listH+GAP+ROW+PAD);
        dialogTitle(card,"Hidden apps",W);
        if(sub!=null){TextView t=text(sub,DIALOG_BODY_SIZE,ink(0x99),"sans-serif");t.setGravity(Gravity.CENTER);card.addView(t,pos(W-PAD*2,EMPTY,PAD,HEAD-8));}
        View first=null;float y=HEAD;
        if(shown>0){
            LinearLayout rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);rows.setClipChildren(false);
            dialogList(card,rows,W,PAD,y,listH);
            for(int i=0;i<list.size();i++){
                final App app=list.get(i);
                FrameLayout row=settingsRow(app.label,i,false,()->{
                    HashSet<String> h=new HashSet<>(prefs.getStringSet("hidden",Collections.emptySet()));h.remove(app.pkg);
                    prefs.edit().putStringSet("hidden",h).apply();hiddenApps(); // the list again, one shorter
                });
                TextView name=(TextView)row.getTag();((FrameLayout.LayoutParams)name.getLayoutParams()).rightMargin=px(110);name.setSingleLine(true);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                TextView detail=text("Unhide   ›",14,0x99FFFFFF,"sans-serif");detail.setGravity(Gravity.RIGHT);row.addView(detail,pos(100,20,W-PAD*2-18-100,12));
                final View.OnFocusChangeListener base=row.getOnFocusChangeListener();
                row.setOnFocusChangeListener((v,f)->{base.onFocusChange(v,f);detail.setTextColor(f?0xFF5B6472:ink(0x99));});detail.setTextColor(ink(0x99));
                LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,px(ROW));if(i<list.size()-1)rp.bottomMargin=px(GAP);rows.addView(row,rp);
                if(first==null)first=row;
            }
            y+=listH+GAP;
        }
        FrameLayout reset=list.isEmpty()?null:settingsRow("Reset",5,true,()->{
            prefs.edit().putStringSet("hidden",new HashSet<String>()).apply();overlayCancel=null;hiddenAtOpen=null;closeOverlay(false);backToSettings(hiddenRow);
        });
        if(reset!=null)card.addView(reset,pos(W-PAD*2,ROW,PAD,y));
        if(first==null)first=reset;
        overlayCancel=()->{ // Back: Settings is rebuilt only if the count it shows has changed; otherwise it is left alone
            boolean changed=!new HashSet<>(prefs.getStringSet("hidden",Collections.emptySet())).equals(hiddenAtOpen);hiddenAtOpen=null;
            if(changed)backToSettings(hiddenRow);};
        final View focus=first;root.post(()->{if(focus!=null)focus.requestFocus();});
    }
    /** The installed apps that can share what you are watching (they may publish to the TV's listings), by name. */
    ArrayList<App> sharingApps(){
        if(sharing==null){ // one permission check per app, made once and again only when the installed apps are read anew
            PackageManager pm=getPackageManager();ArrayList<App> out=new ArrayList<>();
            for(App a:apps)if(ContinueWatching.shares(pm,a.pkg))out.add(a);
            Collections.sort(out,(x,y)->x.label.compareToIgnoreCase(y.label));
            sharing=out;
        }
        return sharing;
    }
    private ArrayList<App> sharing;
    /** What Settings shows beside Watch sources: All, None, or how many of them are on. */
    String sharedLabel(){
        ArrayList<App> list=sharingApps();Set<String> off=prefs.getStringSet(ContinueWatching.OFF,Collections.emptySet());
        int on=0;for(App a:list)if(!off.contains(a.pkg))on++;
        return list.isEmpty()?"None":on==list.size()?"All":on==0?"None":on+" of "+list.size();
    }
    /** Settings → Watch sources: the apps that can share what you are watching, each ticked while Continue Watching
     *  shows it. OK on one switches it on or off, at once; Back closes, and Settings is rebuilt only if the choice changed. */
    Set<String> sharedAtOpen;
    void sharedApps(){
        final ArrayList<App> list=sharingApps();
        final Set<String> off=new HashSet<>(prefs.getStringSet(ContinueWatching.OFF,Collections.emptySet()));
        if(sharedAtOpen==null)sharedAtOpen=new HashSet<>(off);
        final float W=400,PAD=18,HEAD=62,ROW=44,GAP=6,EMPTY=64;final float listH=list.isEmpty()?0:listHeight(list.size(),7,ROW,GAP);
        FrameLayout card=settingsOverlay(W,list.isEmpty()?HEAD+EMPTY+PAD:HEAD+listH+PAD);
        dialogTitle(card,"Watch sources",W);
        View first=null;
        if(list.isEmpty()){
            TextView t=text("No app on this TV shares what you are watching.",DIALOG_BODY_SIZE,ink(0x99),"sans-serif");t.setGravity(Gravity.CENTER);card.addView(t,pos(W-PAD*2,EMPTY,PAD,HEAD-8));
        }else{
            LinearLayout rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);rows.setClipChildren(false);
            dialogList(card,rows,W,PAD,HEAD,listH);
            for(int i=0;i<list.size();i++){
                final App app=list.get(i);
                final TextView[] tick=new TextView[1];
                FrameLayout row=settingsRow(app.label,i,false,true,()->{
                    if(!off.remove(app.pkg))off.add(app.pkg);
                    prefs.edit().putStringSet(ContinueWatching.OFF,new HashSet<>(off)).apply();
                    tick[0].setAlpha(off.contains(app.pkg)?0:1);
                });
                tick[0]=(TextView)row.getChildAt(1); // settingsRow puts the tick after the name
                tick[0].setAlpha(off.contains(app.pkg)?0:1);
                row.setContentDescription(app.label);
                LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,px(ROW));if(i<list.size()-1)rp.bottomMargin=px(GAP);rows.addView(row,rp);
                if(first==null)first=row;
            }
        }
        overlayCancel=()->{
            boolean changed=!new HashSet<>(prefs.getStringSet(ContinueWatching.OFF,Collections.emptySet())).equals(sharedAtOpen);sharedAtOpen=null;
            if(changed)backToSettings(sharedRow);};
        final View focus=first;root.post(()->{if(focus!=null)focus.requestFocus();});
    }

    /* ---------- Settings ---------- */
    /** The Settings list (captions and rows, in order), so the page can bring them in together. */
    LinearLayout settingsList;
    void settings(boolean focus) {
        TextView title=text("Settings",TITLE_SIZE,ink(0xFF),"sans-serif-medium"); title.setLetterSpacing(TITLE_TRACKING); shadow(title,10);
        content.addView(title,pos(450,52+titleGrowth(),48,TITLE_Y));
        // The list scrolls itself (reveal): the stock ScrollView stops a focused row flush with its edge, where the
        // row's lift and shadow were cut off. Rows scroll away under a soft edge, not over the title.
        ScrollView sv=new ScrollView(this){@Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect){return 0;}};
        sv.setVerticalScrollBarEnabled(false); sv.setClipToPadding(false); sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setVerticalFadingEdgeEnabled(true); sv.setFadingEdgeLength(px(40));
        // No padding on the ScrollView itself: Android fades only the area inside a view's padding, which left the
        // shadow outside it unfaded, as a visible rectangle. The room for the focus lift is the list's padding.
        LinearLayout list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); list.setPadding(px(22),px(12),px(22),px(48)); list.setClipChildren(false); list.setClipToPadding(false);
        sv.addView(list);settingsScroll=sv;settingsList=list;
        FrameLayout frame=new FrameLayout(this); frame.setTag("scroll-frame"); frame.addView(sv,new FrameLayout.LayoutParams(-1,-1)); content.addView(frame,pos(520,400-titleGrowth(),26,138+titleGrowth()));
        if(settingsPreview!=null)settingsPreview.stop();
        settingsPreview=new SettingsPreview(this);content.addView(settingsPreview.pane,pos(SettingsPreview.PANE_W,SettingsPreview.PANE_H,560,192)); // what the focused setting looks like
        ArrayList<View> controls=new ArrayList<>();
        caption(list,"System",true);
        controls.add(option(list,"TV settings",()->"",null,()->startActivity(new Intent(Settings.ACTION_SETTINGS)),()->preview(null)));
        caption(list,"Appearance",false);
        controls.add(option(list,"Wallpaper",this::wallpaperLabel,null,this::wallpaperPicker,()->preview(null)));
        controls.add(option(list,"Smooth motion",null,"motion",()->preview("motion",true),()->preview("motion")));
        caption(list,"Home",false);
        final View[] shared=new View[1];
        controls.add(option(list,"Continue Watching",null,"cw",()->{fold(shared[0],prefs.getBoolean("cw",true),true);preview("cw",true);},()->preview("cw")));
        sharedRow=controls.size();
        shared[0]=option(list,"Watch sources",this::sharedLabel,null,this::sharedApps,()->preview("cw"));
        controls.add(shared[0]);fold(shared[0],prefs.getBoolean("cw",true),false); // the apps row folds away with Continue Watching
        controls.add(option(list,"Clock",null,"clock",()->preview("clock",true),()->preview("clock")));
        final View[] where=new View[1];
        controls.add(option(list,"Weather",null,"weather",()->{showWeather();refreshWeather();fold(where[0],prefs.getBoolean("weather",true),true);preview("clock",true);},()->preview("clock")));
        locationRow=controls.size();
        where[0]=option(list,"Weather location",()->{Places.Place p=Places.pinned(prefs);return p==null?"Automatic":p.name;},null,this::locationPicker,()->preview("clock"));
        controls.add(where[0]);fold(where[0],prefs.getBoolean("weather",true),false); // the location row folds away with the weather
        caption(list,"Miscellaneous",false);
        hiddenRow=controls.size();
        controls.add(option(list,"Hidden apps",()->{int n=0;Set<String> h=prefs.getStringSet("hidden",Collections.emptySet());for(App a:apps)if(h.contains(a.pkg))n++;return n==0?"None":String.valueOf(n);},null,this::hiddenApps,()->preview(null)));
        launcherRow=controls.size();
        controls.add(option(list,"Default launcher",this::launcherLabel,null,this::homeScreen,()->preview(null)));
        content.setTag(controls);
        if (focus) root.post(()->controls.get(0).requestFocus());
    }
    void caption(LinearLayout list,String label,boolean first){
        TextView c=text(label,HEADING_SIZE,ink(light?0xB3:0x99),"sans-serif-medium");c.setLetterSpacing(HEADING_TRACKING);c.setPadding(px(10),0,0,0);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,px(20));lp.topMargin=px(first?0:12);lp.bottomMargin=px(6);list.addView(c,lp);
    }
    ScrollView settingsScroll;ValueAnimator settingsGlide;int locationRow,hiddenRow,launcherRow,sharedRow;
    /** Scrolls the settings list so the focused row, with room for its lift and shadow (and its group's caption
     *  above the first row of a group), clears the faded edges. */
    void reveal(View row){
        ScrollView sv=settingsScroll;if(sv==null||row.getParent()==null||row.getParent().getParent()!=sv)return;
        ViewGroup list=(ViewGroup)row.getParent();int i=list.indexOfChild(row),top=row.getTop(),bottom=row.getBottom();
        // A group title above the row is scrolled into view with it. A row folded away (Weather location with Weather off) is
        // not a title: it is hidden, its top is 0, and taking it for one scrolled the list to the top.
        int before=i-1;while(before>=0&&list.getChildAt(before).getVisibility()==View.GONE)before--;
        if(before>=0&&list.getChildAt(before).getVisibility()==View.VISIBLE&&!list.getChildAt(before).isFocusable()&&list.getChildAt(before) instanceof TextView)top=list.getChildAt(before).getTop();
        if(i<=1)top=0;
        int margin=px(54),h=sv.getHeight(),y=sv.getScrollY(),max=Math.max(0,list.getHeight()-h),target=y;
        if(top-margin<y)target=top-margin;else if(bottom+margin>y+h)target=bottom+margin-h;
        target=Math.max(0,Math.min(max,target));
        if(settingsGlide!=null)settingsGlide.cancel();
        if(target==y)return;
        if(!motion()){sv.scrollTo(0,target);return;}
        settingsGlide=ValueAnimator.ofInt(y,target);settingsGlide.setDuration(420);settingsGlide.setInterpolator(ease);
        settingsGlide.addUpdateListener(a->sv.scrollTo(0,(int)a.getAnimatedValue()));settingsGlide.start();
    }
    /** A settings row that opens and folds away as the switch above it is turned on and off: its height and opacity change
     *  together, and while it is folded it cannot take focus. */
    void fold(final View row,final boolean show,boolean animate){
        if(row==null)return;
        final LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)row.getLayoutParams();
        final int full=px(44),gap=px(6);
        row.animate().cancel();
        row.setFocusable(show);row.setFocusableInTouchMode(show);
        if(!animate||!motion()){row.setVisibility(show?View.VISIBLE:View.GONE);row.setAlpha(1);lp.height=full;lp.bottomMargin=gap;row.setLayoutParams(lp);return;}
        row.setVisibility(View.VISIBLE);
        final ValueAnimator a=ValueAnimator.ofFloat(show?0:1,show?1:0);a.setDuration(show?320:240);a.setInterpolator(ease);
        a.addUpdateListener(v->{float f=(float)v.getAnimatedValue();lp.height=Math.round(full*f);lp.bottomMargin=Math.round(gap*f);row.setLayoutParams(lp);row.setAlpha(f);});
        a.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator x){if(!show)row.setVisibility(View.GONE);}});
        a.start();
    }
    /** Back on the Settings list after a dialog: the page is built again (a value in it may have changed) but stays scrolled where
     *  it was, so the row that opened the dialog is simply highlighted again, with no slide down the list to find it. */
    @SuppressWarnings("unchecked") void backToSettings(final int focusRow){
        final int y=settingsScroll!=null?settingsScroll.getScrollY():0;
        showPage("settings",false);
        final ScrollView sv=settingsScroll;if(sv==null){controlsFocus(focusRow);return;}
        // The new list starts at the top. Once it has been measured (it has a height and so does what it holds), and before it is
        // first drawn, put it back where it was and focus the row. Waiting for the measuring is what makes the scroll stick.
        sv.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                View child=sv.getChildAt(0);
                if(sv.getHeight()==0||child==null||child.getHeight()==0)return true; // not measured yet: try again at the next frame
                sv.getViewTreeObserver().removeOnPreDrawListener(this);
                sv.scrollTo(0,Math.min(y,Math.max(0,child.getHeight()-sv.getHeight())));
                Object tag=content.getTag();if(tag instanceof ArrayList){ArrayList<View> rows=(ArrayList<View>)tag;if(focusRow<rows.size())rows.get(focusRow).requestFocus();}
                return true;
            }
        });
    }
    void locationPicker(){new LocationPicker(this);}

    boolean toggleOn(String key){return key.equals("motion")?motion():prefs.getBoolean(key,true);}
    static View firstRow(LinearLayout parent){for(int i=0;i<parent.getChildCount();i++)if(parent.getChildAt(i).isFocusable())return parent.getChildAt(i);return null;}
    @SuppressWarnings("unchecked") void controlsFocus(int i) { root.post(()-> { Object tag=content.getTag(); if(tag instanceof ArrayList) ((ArrayList<View>)tag).get(i).requestFocus(); }); }
    /* The switch, shaped as Google TV draws it (TV Material 3): a 40 × 24 track; on, a filled track and an 18 knob; off, an
     *  outlined track (1.5) and a 12 knob. Coloured in Luma's own ink, no accent: on dark glass the on track is white with a
     *  graphite knob; on the white focused row and on pale wallpapers it turns graphite with a white knob. Off is the ink
     *  faded: a faint track, a half-strength border and knob. */
    static final int GRAPHITE=0xFF1D1D1F;
    void paintSwitch(View track,View knob,boolean on,boolean lightColours){
        int strong=lightColours?GRAPHITE:0xF2FFFFFF,under=lightColours?Color.WHITE:GRAPHITE,faded=lightColours?0x8C1D1D1F:0x8CFFFFFF;
        GradientDrawable t=shape(on?strong:(lightColours?0x141D1D1F:0x1FFFFFFF),12);
        if(!on)t.setStroke(Math.max(1,Math.round(1.5f*unit)),faded);
        track.setBackground(t);
        knob.setBackground(shape(on?under:faded,9));knob.setElevation(0);
    }
    /** A settings row: either a value with a chevron, or a switch (Google TV style, paintSwitch) bound to a preference. */
    View option(LinearLayout parent,String title,java.util.function.Supplier<String> value,String toggle,Runnable action){return option(parent,title,value,toggle,action,()->{});}
    /** This TV, beside the Settings list: an icon, its name, its maker and model, and its Android version. */
    /** The preview beside the Settings list (null off the Settings page, where preview calls do nothing). */
    SettingsPreview settingsPreview;
    void preview(String kind){preview(kind,false);}
    void preview(String kind,boolean again){if(settingsPreview!=null)settingsPreview.show(kind,again);}
    View option(LinearLayout parent,String title,java.util.function.Supplier<String> value,String toggle,Runnable action,Runnable onFocus) {
        FrameLayout row=new FrameLayout(this);row.setFocusable(true);row.setFocusableInTouchMode(true);row.setSoundEffectsEnabled(false);
        // The name, the value and the switch are all centred on the row's middle (22 of 44): the texts fill the row's height and centre their line in it.
        TextView name=text(title,15,Color.WHITE,"sans-serif-medium");name.setGravity(Gravity.CENTER_VERTICAL);row.addView(name,pos(300,44,18,0));
        TextView detail=value==null?null:text(value.get()+(value.get().equals("")?"›":"   ›"),14,0x99FFFFFF,"sans-serif");
        if(detail!=null){detail.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);row.addView(detail,pos(200,44,258,0));}
        final View track=new View(this),knob=new View(this);
        if(toggle!=null){row.addView(track,pos(40,24,418,10));row.addView(knob,pos(18,18,421,13));} // the knob is 18 on and 12 off (scaled), centred in the track's ends
        Runnable paint=()->{boolean f=row.hasFocus();row.setBackground(shape(f?0xFAFFFFFF:light?0x8CFFFFFF:0x14FFFFFF,14));name.setTextColor(f?0xFF111827:ink(0xFF));
            if(detail!=null)detail.setTextColor(f?0xFF5B6472:ink(0x99));
            if(toggle!=null){boolean on=toggleOn(toggle);paintSwitch(track,knob,on,f||light);
                float x=on?px(16):0,sc=on?1f:12/18f;knob.animate().cancel();
                if(motion())knob.animate().translationX(x).scaleX(sc).scaleY(sc).setDuration(260).setInterpolator(spring).start();else{knob.setTranslationX(x);knob.setScaleX(sc);knob.setScaleY(sc);}}};
        paint.run();
        row.setOnFocusChangeListener((v,f)->{paint.run();row.animate().cancel();if(motion())row.animate().scaleX(f?1.02f:1).scaleY(f?1.02f:1).setDuration(300).setInterpolator(spring).start();else{row.setScaleX(f?1.02f:1);row.setScaleY(f?1.02f:1);}row.setElevation(px(f?10:0));if(f){onFocus.run();navigationSound(parent.indexOfChild(row));reveal(row);}});
        row.setOnClickListener(v->{sound();
            if(toggle!=null){boolean on=toggleOn(toggle);prefs.edit().putBoolean(toggle,!on).apply();
                if(toggle.equals("clock"))clock.setVisibility(!on?View.VISIBLE:View.GONE);paint.run();}
            action.run();});
        row.setContentDescription(title);
        if(toggle!=null)row.setAccessibilityDelegate(new View.AccessibilityDelegate(){ // TalkBack reads it as a switch, on or off
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.Switch");info.setCheckable(true);info.setChecked(toggleOn(toggle));}
        });
        row.setOnKeyListener((v,key,e)-> {if(e.getAction()==KeyEvent.ACTION_DOWN && key==KeyEvent.KEYCODE_DPAD_UP && firstRow(parent)==row) {tabs.get(2).requestFocus();return true;}return false;});
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,px(44));lp.bottomMargin=px(6);parent.addView(row,lp);return row;
    }
    @Override public void onBackPressed() {
        if (overlay!=null) { closeOverlay(true); return; }
        if (!page.equals("home")) {showPage("home",false);tabs.get(0).requestFocus();} // back to Home: the Home tab stays highlighted
        else if (scroll!=null && scroll.getScrollY()>0) {scroll.smoothScrollTo(0,0);if(!tiles.isEmpty())tiles.get(0).requestFocus();}
        else tabs.get(0).requestFocus();
    }


    /** Native property animations keep the static card artwork cached on the GPU. */
    static final float ZOOM=1.05f;
    /** The corner of an app card, its focus ring and the card that grows from it: the Continue Watching card's 12. */
    static final float CARD_RADIUS=12;
    static final float TILE_W=132,TILE_GAP=14.4f,LABEL_Y=86,ROW=118; // 10 above and 10 below the name, so it sits midway between its card and the next row


    static final String[] WALLPAPERS={"Fjord","Dusk","Graphite","Milky Way","Calm Sea","Dawn","Silk","Silver"};
    /** Silver is one choice with two pictures: SILVER by day, SILVER_NIGHT after sunset (see variant()). */
    static final int SILVER=7,SILVER_NIGHT=8,ONLINE=9;
    static final int[] PHOTOS={R.drawable.wp_milkyway,R.drawable.wp_sea,R.drawable.wp_dawn,R.drawable.wp_silk,R.drawable.wp_silver_day,R.drawable.wp_silver_night};
    static final int[] THUMBS={R.drawable.thumb_0,R.drawable.thumb_1,R.drawable.thumb_2,R.drawable.thumb_3,R.drawable.thumb_4,R.drawable.thumb_5,R.drawable.thumb_6,R.drawable.thumb_7};
    int colorFor(String pkg) {return 0xFF293341;}
}
