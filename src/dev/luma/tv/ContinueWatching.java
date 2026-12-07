package dev.luma.tv;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.app.Activity;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;

/** Continue Watching: what you were watching, from the channel an app keeps for it on Android TV (a channel named
 *  "Continue Watching" or "Resume", as Stremio and Nuvio publish) and from the system's Watch Next list, where apps such as
 *  JioHotstar and Prime Video publish. Of Watch Next only the entries marked as continue (something started and not
 *  finished, with a position to resume from, and not live) are read; next episodes, new releases, watchlist suggestions and
 *  live channels are not. The five latest watches are shown; OK resumes one in its app. Reading channels needs the TV
 *  listings permission. Nothing leaves the TV except poster pictures loaded from the apps' own links. It sits under the
 *  favourites on Home with no card of its own: a heading, then the pictures, as on the Apple TV app. */
final class ContinueWatching extends FrameLayout {
    static final Uri CHANNELS=Uri.parse("content://android.media.tv/channel"),PREVIEW=Uri.parse("content://android.media.tv/preview_program"),WATCH_NEXT=Uri.parse("content://android.media.tv/watch_next_program");
    /** Begun and not finished; the other Watch Next types are the next episode, a new one and the user's watchlist. */
    static final int TYPE_CONTINUE=android.media.tv.TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE;
    static final String LISTINGS="android.permission.READ_TV_LISTINGS";
    /** What an app needs to publish to the TV's listings (its channels and Watch Next), so what an app that can share what you
     *  are watching holds, whether or not it has anything in progress now. */
    static final String PUBLISH="com.android.providers.tv.permission.WRITE_EPG_DATA";
    /** The preference holding the packages the user switched off in Settings (none: every app that shares is shown). */
    static final String OFF="cwOff";
    static boolean shares(PackageManager pm,String pkg){return pm.checkPermission(PUBLISH,pkg)==PackageManager.PERMISSION_GRANTED;}
    static final int SLOTS=5;
    /** The shelf is as wide as the row of six favourites above it (6 × 132 + 5 × 14.4 = 864), and its five cards fill it
     *  exactly, so both rows end at the same right edge. */
    static final float GAP_X=14,CARD_Y=34,WIDTH=6*MainActivity.TILE_W+5*MainActivity.TILE_GAP,CARD_W=(WIDTH-(SLOTS-1)*GAP_X)/SLOTS,HEIGHT=186;
    /** Posters already decoded, by link: Home rebuilds often (every return from an app), posters rarely change. */
    static final LinkedHashMap<String,Bitmap> posters=new LinkedHashMap<String,Bitmap>(16,.75f,true){@Override protected boolean removeEldestEntry(Map.Entry<String,Bitmap> e){return size()>12;}};
    static final class Item{String key,title,line,detail,pkg,art;Intent intent;float progress=-1;boolean app,allow;long recent;}

    /** What Home gives the shelf: the launcher's sizes, sounds, hero line and apps. */
    interface Host{
        float unit();boolean light();boolean motion();
        void step(int index);void open();
        void hero(String key,String title,String detail,String pkg);
        /** The favourite nearest to screenX, to go up to. */
        View down(float screenX);
        App app(String pkg);View art(String pkg);
        /** The installed apps have been read (until then every channel looks like it belongs to no app). */
        boolean appsReady();
        void launch(String pkg);void start(Intent intent);
        SharedPreferences prefs();Activity activity();
    }
    final Host host;
    final float cardW=CARD_W,cardH=CARD_W*9/16;
    final PathInterpolator ease=new PathInterpolator(.22f,1f,.36f,1f);
    final FrameLayout cards;
    final TextView heading;
    String shown=null;   // null: nothing shown yet
    boolean active;

    ContinueWatching(Context context,Host host){
        super(context);this.host=host;setClipChildren(false);setClipToPadding(false);
        heading=text("Continue Watching",MainActivity.HEADING_SIZE,ink(light()?0xB3:0x99),"sans-serif-medium");heading.setLetterSpacing(MainActivity.HEADING_TRACKING);shadow(heading,6);addView(heading,pos(WIDTH,18,1,4));
        cards=new FrameLayout(context);cards.setClipChildren(false);cards.setClipToPadding(false);addView(cards,new LayoutParams(-1,-1));
        loading(); // the shelf's shape at once, until the list has been read
        refresh();
    }
    boolean light(){return host.light();}
    boolean motion(){return host.motion();}
    int px(float v){return Math.round(v*host.unit());}
    int ink(int alpha){return (alpha<<24)|(light()?0x1D1D1F:0xFFFFFF);}
    LayoutParams pos(float width,float height,float x,float y){LayoutParams p=new LayoutParams(px(width),px(height));p.leftMargin=px(x);p.topMargin=px(y);return p;}
    TextView text(String value,float size,int color,String family){
        TextView t=new TextView(getContext());t.setText(value);t.setTextColor(color);t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px(size)*MainActivity.textScale(getContext()));
        t.setTypeface(Typeface.create(family,Typeface.NORMAL));t.setIncludeFontPadding(false);t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);return t;
    }
    /** Text straight on the wallpaper gets a soft shadow on dark looks, as the hero line and the app names do. */
    void shadow(TextView t,float radius){if(light())t.setShadowLayer(0,0,0,0);else t.setShadowLayer(px(radius),0,px(1),0x66000000);}
    GradientDrawable round(int color,float radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(px(radius));return d;}
    void press(View v){
        if(!motion())return;v.animate().cancel();
        v.animate().scaleX(.96f).scaleY(.96f).setDuration(70).setInterpolator(ease).withEndAction(()->v.animate().scaleX(1).scaleY(1).setDuration(300).setInterpolator(ease).start()).start();
    }
    void setActive(boolean value){active=value;}
    /** Reads the list again off the main thread. Home asks on every return from an app, and on creation too: a request that
     *  arrives while one is being read waits for it and reads once more, rather than running beside it. */
    private boolean loading,again;   // main thread only
    void refresh(){
        if(loading){again=true;return;}
        loading=true;
        final Context app=getContext().getApplicationContext();
        Io.POOL.execute(()->{
            ArrayList<Item> items;try{items=load(app);}catch(RuntimeException e){items=null;}   // a failed read must not leave the shelf waiting for ever
            final ArrayList<Item> got=items;
            post(()->{loading=false;if(got!=null)show(got);if(again){again=false;refresh();}});
        });
    }

    private ArrayList<Item> load(Context context){
        ArrayList<Item> items=new ArrayList<>();
        boolean listings=context.checkSelfPermission(LISTINGS)==PackageManager.PERMISSION_GRANTED;
        boolean exists=true;try{context.getPackageManager().getPermissionInfo(LISTINGS,0);}catch(PackageManager.NameNotFoundException e){exists=false;}   // no TV provider (not a TV): no Watch Next to ask for
        if(listings){
            // What apps list in their own "Continue Watching" channel, then the in-progress entries of Watch Next. A title an
            // app lists in both is kept once, before the five are chosen.
            Set<String> off=host.prefs().getStringSet(OFF,Collections.emptySet());   // apps switched off in Settings
            ArrayList<Item> all=continueChannels(context,off);all.addAll(watchNext(context,off));
            HashSet<String> seen=new HashSet<>();ArrayList<Item> unique=new ArrayList<>();
            for(Item i:all)if(seen.add(i.pkg+"|"+i.title))unique.add(i);
            items.addAll(latest(unique));
        }
        if(!listings&&exists){Item i=new Item();i.allow=true;i.key="allow";i.title="Continue watching";i.line="Allow access";i.detail="Allow Luma to read the Continue watching list that your apps share with Android TV.";items.add(i);}
        return items;
    }
    /** The latest watches across apps: each app's items stay in the app's own order, the app whose list changed last goes
     *  first, and the apps take turns (first of each, then second of each) until SLOTS are filled. */
    private ArrayList<Item> latest(ArrayList<Item> all){
        LinkedHashMap<String,ArrayList<Item>> byApp=new LinkedHashMap<>();
        for(Item i:all){ArrayList<Item> list=byApp.get(i.pkg);if(list==null){list=new ArrayList<>();byApp.put(i.pkg,list);}list.add(i);}
        ArrayList<ArrayList<Item>> apps=new ArrayList<>(byApp.values());
        Collections.sort(apps,(a,b)->Long.compare(newest(b),newest(a)));
        ArrayList<Item> out=new ArrayList<>();
        for(int round=0;out.size()<SLOTS;round++){boolean any=false;for(ArrayList<Item> list:apps)if(round<list.size()&&out.size()<SLOTS){out.add(list.get(round));any=true;}if(!any)break;}
        return out;
    }
    private static long newest(ArrayList<Item> list){long n=0;for(Item i:list)n=Math.max(n,i.recent);return n;}

    /** A program as the TV provider holds it, before it becomes a card. */
    static final class Row{long id,position,duration,recent;int weight;String pkg,title,episodeTitle,season,episode,art,intent;}
    /** The columns channel programs and Watch Next programs share, in the order read() takes them. */
    static final String[] PROGRAM={"_id","package_name","title","episode_title","season_display_number","episode_display_number","poster_art_uri","thumbnail_uri","intent_uri","last_playback_position_millis","duration_millis"};
    static String[] columns(String... more){String[] all=Arrays.copyOf(PROGRAM,PROGRAM.length+more.length);System.arraycopy(more,0,all,PROGRAM.length,more.length);return all;}
    /** The shared columns of the cursor's row. The picture is the wide thumbnail when there is one, else the poster. */
    private static Row read(Cursor c,String pkg){
        Row r=new Row();r.id=c.getLong(0);r.pkg=pkg;r.title=c.getString(2);r.episodeTitle=c.getString(3);r.season=c.getString(4);r.episode=c.getString(5);
        r.art=c.getString(7)!=null?c.getString(7):c.getString(6);r.intent=c.getString(8);r.position=c.getLong(9);r.duration=c.getLong(10);return r;
    }

    /** What apps list in a channel of their own named "Continue Watching" (or "Resume"): Android TV's preview channels, which
     *  some apps use instead of, or as well as, Watch Next. Channels the user has not added to the TV's own Home are read too.
     *  Within a channel the app's own order is kept, which is most recent first. */
    private ArrayList<Item> continueChannels(Context context,Set<String> off){
        ArrayList<Item> none=new ArrayList<>();HashMap<Long,String> channels=new HashMap<>();
        try(Cursor c=context.getContentResolver().query(CHANNELS,new String[]{"_id","package_name","display_name"},null,null,null)){
            while(c!=null&&c.moveToNext()){
                String name=c.getString(2),pkg=c.getString(1);if(name==null||pkg==null||host.app(pkg)==null||off.contains(pkg))continue;
                String n=name.toLowerCase(Locale.ENGLISH);if(n.contains("continue")||n.contains("resume"))channels.put(c.getLong(0),pkg);
            }
        }catch(RuntimeException e){return none;}
        if(channels.isEmpty())return none;
        ArrayList<Row> rows=new ArrayList<>();
        try(Cursor c=context.getContentResolver().query(PREVIEW,columns("channel_id","browsable","weight"),null,null,null)){   // the provider allows no selection: rows are filtered here
            while(c!=null&&c.moveToNext()){
                String pkg=channels.get(c.getLong(11));if(pkg==null||(!c.isNull(12)&&c.getInt(12)==0))continue;
                Row r=read(c,pkg);r.weight=c.getInt(13);r.recent=r.id;rows.add(r);   // a channel has no time of its own: a later id is a later listing
            }
        }catch(RuntimeException e){return none;}
        Collections.sort(rows,(a,b)->a.weight!=b.weight?Integer.compare(b.weight,a.weight):Long.compare(a.id,b.id)); // heavier first, then the order the app listed them in
        return build(rows,"ch:");
    }
    /** The in-progress entries of the system's Watch Next list, newest engagement first. That is the "continue" type, with a
     *  position to resume from, not live and not finished. Next episodes, new releases, watchlist entries and live channels
     *  (JioTV+ lists the one you tuned to) are suggestions or a place to tune, not something started, and are left out. */
    private ArrayList<Item> watchNext(Context context,Set<String> off){
        ArrayList<Row> rows=new ArrayList<>();
        try(Cursor c=context.getContentResolver().query(WATCH_NEXT,columns("watch_next_type","last_engagement_time_utc_millis","live","browsable"),null,null,null)){
            while(c!=null&&c.moveToNext()){
                String pkg=c.getString(1);
                if(pkg==null||c.isNull(11)||c.getInt(11)!=TYPE_CONTINUE||host.app(pkg)==null||off.contains(pkg))continue;
                if(!c.isNull(13)&&c.getInt(13)==1||!c.isNull(14)&&c.getInt(14)==0)continue;   // live, or hidden by the user
                Row r=read(c,pkg);
                if(r.position<=0||r.duration>0&&r.position>=r.duration)continue;   // not begun, or finished and not yet removed by its app
                r.recent=c.getLong(12);rows.add(r);
            }
        }catch(RuntimeException e){return new ArrayList<>();}
        Collections.sort(rows,(a,b)->Long.compare(b.recent,a.recent));
        return build(rows,"wn:");
    }
    /** Turns rows, in the order to show them, into cards' items. */
    private ArrayList<Item> build(ArrayList<Row> rows,String keyPrefix){
        ArrayList<Item> out=new ArrayList<>();
        for(Row r:rows){
            if(r.title==null)continue;
            Item i=new Item();i.pkg=r.pkg;i.recent=r.recent;i.key=keyPrefix+r.id;i.title=r.title;i.art=r.art;
            try{if(r.intent!=null)i.intent=Intent.parseUri(r.intent,Intent.URI_INTENT_SCHEME);}catch(Exception ignored){}
            boolean started=r.duration>0&&r.position>0;if(started)i.progress=Math.max(.03f,Math.min(1,r.position/(float)r.duration));
            String episode=r.season!=null&&r.episode!=null?"S"+r.season+" E"+r.episode:r.episode!=null?"Episode "+r.episode:"";
            String state=started?left(r.duration-r.position):"";
            i.line=join(episode,state);if(i.line.isEmpty())i.line=host.app(r.pkg).label; // the app's icon says where it is from; its name only when there is nothing else
            i.detail=join(join(episode,r.episodeTitle==null?"":r.episodeTitle),state);
            out.add(i);
        }
        return out;
    }
    static String join(String a,String b){return a==null||a.isEmpty()?(b==null?"":b):b==null||b.isEmpty()?a:a+" · "+b;}
    static String left(long ms){long m=Math.max(1,ms/60000);return m<60?m+" min left":m/60+" h "+(m%60>0?m%60+" min ":"")+"left";}

    /** Rebuilds the cards only when the list changed, and keeps focus on the same slot. */
    private void show(ArrayList<Item> items){
        if(!isAttachedToWindow()||items.isEmpty()&&!host.appsReady())return; // too early to say the list is empty: keep the placeholders
        StringBuilder key=new StringBuilder();for(Item i:items)key.append(i.key).append('|').append(i.line).append('|').append(i.progress).append(';');
        if(key.toString().equals(shown))return;shown=key.toString();
        int focusedSlot=-1;for(int s=0;s<cards.getChildCount();s++)if(cards.getChildAt(s).hasFocus())focusedSlot=s;
        cards.removeAllViews();real=!items.isEmpty();
        if(items.isEmpty())placeholder();
        for(int s=0;s<items.size();s++)cards.addView(card(items.get(s),s),pos(cardW,cardH+50,s*(cardW+GAP_X),CARD_Y));
        if(focusedSlot>=0&&cards.getChildCount()>0)cards.getChildAt(Math.min(focusedSlot,cards.getChildCount()-1)).requestFocus();
    }
    /** The first card, nearest the favourites' left edge or to screenX, for the favourites to go down to. */
    View below(float screenX){
        View best=null;float score=Float.MAX_VALUE;int[] l=new int[2];
        for(int i=0;i<cards.getChildCount();i++){View v=cards.getChildAt(i);v.getLocationOnScreen(l);float d=Math.abs(l[0]+v.getWidth()/2f-screenX);if(d<score){score=d;best=v;}}
        return best;
    }
    boolean real;
    boolean hasCards(){return real&&cards.getChildCount()>0;}
    /** While the list is read: five quiet cards (one per slot) in the real cards' size, fading left to right, as the apps row does. */
    private void loading(){
        for(int s=0;s<SLOTS;s++){
            View ghost=new View(getContext());ghost.setBackground(round(ink(0x14),12));ghost.setAlpha(1f-s*.15f);
            cards.addView(ghost,pos(cardW,cardH,s*(cardW+GAP_X),CARD_Y));
            View t=new View(getContext());t.setBackground(round(ink(0x10),4));t.setAlpha(1f-s*.15f);cards.addView(t,pos(cardW*.6f,9,s*(cardW+GAP_X)+1,CARD_Y+cardH+13));
        }
    }
    /** Nothing to continue yet: one muted line, centred where the cards would be. */
    private void placeholder(){
        TextView t=text("Start watching content to show here.",15,ink(0x80),"sans-serif");shadow(t,5);t.setGravity(Gravity.CENTER);
        cards.addView(t,pos(WIDTH,20,0,CARD_Y+cardH/2-10));
    }
    private View card(Item item,int slot){
        Context c=getContext();
        FrameLayout cell=new FrameLayout(c);cell.setClipChildren(false);
        FrameLayout face=new FrameLayout(c);face.setClipToOutline(true);face.setElevation(px(2));
        GradientDrawable bg=round(item.allow?(light()?0x14000000:0x1AFFFFFF):0xFF1C1C1E,12);face.setBackground(bg);
        cell.addView(face,pos(cardW,cardH,0,0));
        if(item.allow){
            Glyph g=new Glyph(c).kind("tv").color(ink(0xD9));face.addView(g,pos(30,30,(cardW-30)/2,cardH/2-24));
            TextView t=text("Allow access",12,ink(0xD9),"sans-serif-medium");t.setGravity(Gravity.CENTER);face.addView(t,pos(cardW,16,0,cardH/2+12));
        } else if(item.app){
            View art=host.art(item.pkg);if(art!=null)face.addView(art,new LayoutParams(-1,-1));
        } else {
            ImageView poster=new ImageView(c);poster.setScaleType(ImageView.ScaleType.CENTER_CROP);face.addView(poster,new LayoutParams(-1,-1));
            View art=host.art(item.pkg);if(art!=null){art.setAlpha(1);face.addView(art,0,new LayoutParams(-1,-1));}
            if(item.art!=null)loadPoster(item.art,poster,art);
            View shade=new View(c);shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x00000000,0x00000000,0x8C000000}));face.addView(shade,new LayoutParams(-1,-1));
            if(item.progress>0){
                View track=new View(c);track.setBackground(round(0x59FFFFFF,1.5f));face.addView(track,pos(cardW-20,3,10,cardH-10));
                View fill=new View(c);fill.setBackground(round(Color.WHITE,1.5f));face.addView(fill,pos((cardW-20)*item.progress,3,10,cardH-10));
            }
        }
        // The same focus ring as the app cards: 1.5 wide (steady without motion), soft white on dark and graphite on
        // light, its outer edge on the card's own 16 corner, breathing while focused.
        float rw=1.5f;
        GradientDrawable rimShape=round(Color.TRANSPARENT,12-rw/2);rimShape.setStroke(px(rw),light()?0xE61D1D1F:0xF2FFFFFF);
        final View ring=new View(c);ring.setBackground(rimShape);ring.setAlpha(0);face.addView(ring,new LayoutParams(-1,-1));
        final android.animation.ObjectAnimator[] pulse=new android.animation.ObjectAnimator[1];
        cell.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){public void onViewAttachedToWindow(View v){}public void onViewDetachedFromWindow(View v){if(pulse[0]!=null){pulse[0].cancel();pulse[0]=null;}}});
        final TextView title=text(item.title,13.5f,ink(0xCC),"sans-serif-medium");shadow(title,5);cell.addView(title,pos(cardW,19,1,cardH+10));
        App source=item.allow?null:host.app(item.pkg);
        boolean icon=source!=null&&source.icon!=null;
        if(icon){
            ImageView badge=new ImageView(c);badge.setImageBitmap(source.icon);badge.setScaleType(ImageView.ScaleType.FIT_CENTER);badge.setClipToOutline(true);
            badge.setOutlineProvider(new ViewOutlineProvider(){@Override public void getOutline(View v,Outline out){out.setRoundRect(0,0,v.getWidth(),v.getHeight(),px(3.5f));}});
            cell.addView(badge,pos(13,13,1,cardH+32.5f)); // centred on the time line below (its centre is cardH+39)
        }
        final TextView line=text(item.line==null?"":item.line,12,ink(light()?0xB3:0x8C),"sans-serif");shadow(line,5);line.setGravity(Gravity.CENTER_VERTICAL);cell.addView(line,pos(cardW-(icon?18:0),16,icon?19:1,cardH+31));
        face.setPivotX(px(cardW/2));face.setPivotY(px(cardH/2));
        cell.setFocusable(true);cell.setFocusableInTouchMode(true);cell.setSoundEffectsEnabled(false);cell.setContentDescription(item.title+(source!=null?", "+source.label:""));
        cell.setOnFocusChangeListener((v,f)->{
            // no zoom: the ring and the lifted shadow show focus
            face.setElevation(px(f?14:2));cell.setTranslationZ(px(f?20:0));
            // The focused card's words brighten with it; the others stay quiet, so the eye lands on one title.
            int tc=ink(f?0xFF:0xCC),lc=light()?ink(f?0xD9:0xB3):ink(f?0xB3:0x8C); // on the pale look 0x8C is too faint (about 3.5:1)
            title.setTextColor(tc);line.setTextColor(lc);
            if(pulse[0]!=null){pulse[0].cancel();pulse[0]=null;}ring.animate().cancel();
            if(!f){if(motion())ring.animate().alpha(0).setDuration(160).setInterpolator(ease).start();else ring.setAlpha(0);}
            else if(!motion())ring.setAlpha(1);
            else ring.animate().alpha(1).setDuration(220).setInterpolator(ease).withEndAction(()->{
                if(cell.hasFocus()&&pulse[0]==null&&ring.getAlpha()>=.99f){
                    android.animation.ObjectAnimator a=android.animation.ObjectAnimator.ofFloat(ring,View.ALPHA,1f,.7f);a.setDuration(1600);a.setRepeatMode(android.animation.ValueAnimator.REVERSE);a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                    a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());a.start();pulse[0]=a;}
            }).start();
            if(f){host.hero("cw:"+item.key,item.title,item.detail,item.allow?null:item.pkg);host.step(slot);}
        });
        cell.setOnClickListener(v->{host.open();press(face);open(item);});
        cell.setOnKeyListener((v,key,e)->{
            if(e.getAction()!=KeyEvent.ACTION_DOWN)return false;
            if(key==KeyEvent.KEYCODE_DPAD_UP){int[] l=new int[2];v.getLocationOnScreen(l);View apps=host.down(l[0]+v.getWidth()/2f);if(apps!=null)apps.requestFocus();return true;}
            if(key==KeyEvent.KEYCODE_DPAD_DOWN)return true;
            if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){ // along the shelf only: the system's own search can jump up to the favourites
                int next=slot+(key==KeyEvent.KEYCODE_DPAD_LEFT?-1:1);
                if(next>=0&&next<cards.getChildCount())cards.getChildAt(next).requestFocus();
                return true; // the shelf ends at either side
            }
            return false;
        });
        return cell;
    }
    private void open(Item item){
        if(item.allow){
            android.app.Activity a=host.activity();
            if(a.shouldShowRequestPermissionRationale(LISTINGS)||!host.prefs().getBoolean("asked_listings",false)){host.prefs().edit().putBoolean("asked_listings",true).apply();a.requestPermissions(new String[]{LISTINGS},7);}
            else host.start(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+a.getPackageName())));
            return;
        }
        if(item.intent!=null){
            // A link such as a stremio:// address can be claimed by more than one app (Stremio and Nuvio both do), and Android then
            // asks which to use. The channel belongs to one app, so the link goes to that app.
            try{
                Intent go=new Intent(item.intent);go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if(go.getPackage()==null&&go.getComponent()==null){
                    Intent own=new Intent(go).setPackage(item.pkg);
                    if(!getContext().getPackageManager().queryIntentActivities(own,0).isEmpty())go=own;
                }
                host.start(go);return;
            }catch(RuntimeException ignored){}
        }
        host.launch(item.pkg);
    }
    /** Loads a poster off the main thread (content:, android.resource: or https: links), scaled to the card. */
    private void loadPoster(String link,ImageView view,View fallback){
        Bitmap cached=posters.get(link);if(cached!=null){view.setImageBitmap(cached);if(fallback!=null)fallback.setVisibility(INVISIBLE);return;}
        final Context context=getContext().getApplicationContext();final int width=px(cardW)*2;
        Io.POOL.execute(()->{
            Bitmap b=null;
            try{
                byte[] data=read(context,link);
                BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,o);
                int sample=1;while(o.outWidth/(sample*2)>=width)sample*=2;
                o=new BitmapFactory.Options();o.inSampleSize=sample;b=BitmapFactory.decodeByteArray(data,0,data.length,o);
            }catch(Exception|OutOfMemoryError ignored){}
            final Bitmap result=b;
            if(result!=null)view.post(()->{synchronized(posters){posters.put(link,result);}view.setImageBitmap(result);view.setAlpha(0f);view.animate().alpha(1).setDuration(motion()?320:0).withEndAction(()->{if(fallback!=null)fallback.setVisibility(INVISIBLE);}).start();});
        });
    }
    private static byte[] read(Context context,String link)throws Exception{
        InputStream in;
        if(link.startsWith("res:")){try(InputStream s=context.getResources().openRawResource(Integer.parseInt(link.substring(4)));java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){byte[] buf=new byte[65536];int n;while((n=s.read(buf))>0)out.write(buf,0,n);return out.toByteArray();}}
        if(link.startsWith("http://")||link.startsWith("https://")){HttpURLConnection c=(HttpURLConnection)new URL(link).openConnection();c.setConnectTimeout(6000);c.setReadTimeout(8000);in=c.getInputStream();}
        else in=context.getContentResolver().openInputStream(Uri.parse(link));
        try(InputStream s=in;java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){byte[] buf=new byte[16384];int n;while((n=s.read(buf))>0&&out.size()<6_000_000)out.write(buf,0,n);return out.toByteArray();}
    }
}
