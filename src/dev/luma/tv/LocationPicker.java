package dev.luma.tv;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Settings → Weather location: Automatic, or any city found by name (Places). Results come as you type;
 *  Search on the keyboard puts it away and moves to the first city. */
final class LocationPicker extends Part {
    static final int SHOWN=5;
    final FrameLayout o=activity.openOverlay(activity.light?0xB3F2F2F5:0xB3000000);
    final EditText field=new EditText(activity);
    final LinearLayout list=new LinearLayout(activity);
    final Runnable search=this::search;
    ArrayList<Places.Place> found;String status;int generation;boolean jump;
    LocationPicker(MainActivity activity){
        super(activity);
        FrameLayout panel=new FrameLayout(activity);panel.setBackground(activity.shape(activity.light?0xFFF2F2F7:0xFF1C1C1E,22));panel.setClipChildren(false);
        // Near the top, not centred: the TV's keyboard covers the lower part of the screen, and the window does not pan.
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(activity.px(520),activity.px(136+(SHOWN+1)*50-6+18));lp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;lp.topMargin=activity.px(28);o.addView(panel,lp);
        activity.dialogTitle(panel,"Weather location",520);
        panel.addView(activity.text("Type a city to search, or let Luma find it from the TV's connection.",MainActivity.DIALOG_BODY_SIZE,activity.ink(0xC2),"sans-serif"),activity.pos(484,20,18,MainActivity.DIALOG_BODY_Y));
        field.setSingleLine(true);field.setHint("Search for a city");field.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,activity.textPx(15));field.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(48)});field.setPadding(activity.px(18),0,activity.px(18),0);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // The field is a Settings row too: a soft card, white with dark text while you type.
        Runnable ring=()->{boolean f=field.hasFocus();field.setBackground(activity.shape(f?0xFAFFFFFF:activity.light?0x8CFFFFFF:0x14FFFFFF,14));field.setTextColor(f?0xFF111827:activity.ink(0xFF));field.setHintTextColor(f?0x99111827:activity.ink(0x80));};ring.run();
        field.setOnFocusChangeListener((v,f)->{ring.run();if(f)activity.navigationSound(0);});
        panel.addView(field,activity.pos(484,44,18,82));
        field.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence c,int a,int b,int d){}
            public void onTextChanged(CharSequence c,int a,int b,int d){}
            public void afterTextChanged(android.text.Editable e){
                activity.root.removeCallbacks(search);generation++;
                if(query().length()<2){found=null;status=null;rows();}else{status="Searching…";if(found==null)rows();activity.root.postDelayed(search,350);}
            }});
        field.setOnEditorActionListener((v,action,e)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH&&action!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
            keyboard(false);
            if(query().length()<2)return true;
            if(found!=null&&!found.isEmpty()&&status==null)list.getChildAt(1).requestFocus();else{jump=true;activity.root.removeCallbacks(search);search();}
            return true;});
        list.setOrientation(LinearLayout.VERTICAL);list.setClipChildren(false);list.setClipToPadding(false);panel.addView(list,activity.pos(484,(SHOWN+1)*50-6,18,136));
        rows();
        // The automatic city may be out of date: look it up again while the picker is open.
        Io.POOL.execute(()->{Places.locate(activity.prefs);activity.root.post(()->{if(activity.overlay==o)rows();});});
        if(activity.motion()){panel.setScaleX(.96f);panel.setScaleY(.96f);panel.animate().scaleX(1).scaleY(1).setDuration(360).setInterpolator(activity.spring).start();}
        activity.root.post(()->{field.requestFocus();keyboard(true);});
    }
    String query(){return field.getText().toString().trim();}
    void keyboard(boolean show){
        android.view.inputmethod.InputMethodManager im=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if(show)im.showSoftInput(field,0);else im.hideSoftInputFromWindow(field.getWindowToken(),0);
    }
    void search(){
        final int ticket=generation;final String q=query();if(q.length()<2)return;
        Io.POOL.execute(()->{
            ArrayList<Places.Place> result=null;try{result=Places.search(q);}catch(Exception ignored){}
            final ArrayList<Places.Place> done=result;
            activity.root.post(()->{
                if(activity.overlay!=o||ticket!=generation)return; // closed, or the text changed meanwhile
                found=done==null?new ArrayList<>():done;
                status=done==null?"Can't search right now. Check the connection.":done.isEmpty()?"No cities called “"+q+"”":null;
                rows();
                if(jump){jump=false;(found.isEmpty()?list.getChildAt(0):list.getChildAt(1)).requestFocus();}
            });
        });
    }
    /** Automatic first, then the search results (or, before a search, the pinned city). Focus stays on the
     *  same row when the list is rebuilt under it. */
    void rows(){
        View had=activity.getCurrentFocus();int at=had!=null&&had.getParent()==list?list.indexOfChild(had):-1;
        list.removeAllViews();
        Places.Place pinned=Places.pinned(activity.prefs),auto=Places.Place.parse(activity.prefs.getString("place_auto",""));if(auto==null)auto=Places.zone(activity);
        row(auto==null?"Automatic":"Automatic  ·  "+auto.name,pinned==null,()->pick(null));
        List<Places.Place> shown=found!=null?found.subList(0,Math.min(SHOWN,found.size())):pinned!=null?Collections.singletonList(pinned):Collections.emptyList();
        for(Places.Place p:shown)row(p.full(),p.same(pinned),()->pick(p));
        if(status!=null&&(found==null||found.isEmpty()||!status.startsWith("Searching"))){
            TextView t=activity.text(status,14,activity.ink(0x99),"sans-serif");t.setGravity(Gravity.CENTER_VERTICAL);t.setPadding(activity.px(18),0,activity.px(18),0);t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            list.addView(t,new LinearLayout.LayoutParams(-1,activity.px(44)));
        }
        if(at>=0){int n=list.getChildCount();View v=null;for(int i=Math.min(at,n-1);i>=0&&v==null;i--)if(list.getChildAt(i).isFocusable())v=list.getChildAt(i);if(v!=null)v.requestFocus();}
    }
    /** One result row, in the Settings look: 44 high with a 6 gap. */
    void row(String label,boolean checked,Runnable action){
        FrameLayout r=activity.settingsRow(label,list.getChildCount(),false,checked,action);
        LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,activity.px(44));rp.bottomMargin=activity.px(6);list.addView(r,rp);
    }
    void pick(Places.Place p){
        Places.pin(activity.prefs,p);keyboard(false);activity.closeOverlay(false);activity.backToSettings(activity.locationRow);
    }
}
