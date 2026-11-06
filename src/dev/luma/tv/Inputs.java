package dev.luma.tv;

import android.app.Activity;
import android.content.*;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import java.util.*;

/** The TV's inputs (its HDMI ports and antenna tuner) for the button at the right of the tab bar. Choosing one switches
 *  the TV with Android TV's standard passthrough link, which the TV's own Live TV app opens; Back or Home returns to Luma.
 *  A device announced over HDMI-CEC is recognised (Devices) and shown under its own name ("PlayStation 5") with its port
 *  beside it; a port renamed in the TV's settings keeps its name. Only TVs list inputs: a TV stick has none (it is
 *  plugged into one), so there the button is not shown. */
final class Inputs {
    static final class Input{String id,name,glyph,vendor,port="";boolean tuner,cec;int state;}
    private Inputs(){}

    /** The inputs to show: hardware passthrough inputs (a CEC device replaces its port), then the tuner of the same
     *  vendor. Streaming apps' own inputs (IPTV and the like) are left out. */
    static ArrayList<Input> list(Context context){
        ArrayList<Input> out=new ArrayList<>();
        TvInputManager manager=(TvInputManager)context.getSystemService(Context.TV_INPUT_SERVICE);
        List<TvInputInfo> all;
        try{all=manager==null?Collections.emptyList():manager.getTvInputList();}catch(RuntimeException e){all=Collections.emptyList();}
        HashMap<String,TvInputInfo> child=new HashMap<>();HashSet<String> vendors=new HashSet<>();
        for(TvInputInfo info:all)if(info.getParentId()!=null)child.put(info.getParentId(),info);
        ArrayList<Input> tuners=new ArrayList<>();
        for(TvInputInfo info:all){
            if(info.getParentId()!=null||safeHidden(info,context))continue;
            boolean passthrough=info.isPassthroughInput(),tuner=info.getType()==TvInputInfo.TYPE_TUNER&&!passthrough;
            if(!passthrough&&!tuner)continue;
            TvInputInfo shown=passthrough&&child.containsKey(info.getId())?child.get(info.getId()):info;
            Input in=new Input();in.id=shown.getId();in.tuner=tuner;in.cec=shown!=info;in.vendor=info.getServiceInfo().packageName;
            in.name=label(shown,context);if(tuner&&(in.name.isEmpty()||in.name.matches("(?i)tv|tuner|antenna|atv|dtv")))in.name="Live TV";
            try{in.state=manager.getInputState(shown.getId());}catch(RuntimeException e){in.state=TvInputManager.INPUT_STATE_CONNECTED;}
            if(tuner)in.glyph="antenna";
            else if(in.cec){int[] cec=cec(shown);Devices.Device d=Devices.identify(in.name,cec[0],cec[1]);in.port=label(info,context);in.name=d.name;in.glyph=d.glyph;}
            else{Devices.Device d=Devices.identify(in.name,-1,-1);in.glyph=d.glyph;} // a port renamed "PlayStation" keeps its name
            if(tuner)tuners.add(in);else{out.add(in);vendors.add(in.vendor);}
        }
        Collections.sort(out,(a,b)->natural(a.cec?a.port:a.name,b.cec?b.port:b.name));
        for(Input t:tuners)if(vendors.contains(t.vendor))out.add(t);
        while(out.size()>6)out.remove(out.size()-1);
        return out;
    }
    /** {vendor ID, CEC device type} of a CEC device input, or -1s. HdmiDeviceInfo is a system API, read by reflection;
     *  the device's name is public (the input's label), so recognition still works when this is refused. */
    private static int[] cec(TvInputInfo info){
        try{Object d=TvInputInfo.class.getMethod("getHdmiDeviceInfo").invoke(info);if(d!=null)return new int[]{(int)d.getClass().getMethod("getVendorId").invoke(d),(int)d.getClass().getMethod("getDeviceType").invoke(d)};}
        catch(ReflectiveOperationException|RuntimeException ignored){}
        return new int[]{-1,-1};
    }
    private static boolean safeHidden(TvInputInfo info,Context c){try{return info.isHidden(c);}catch(RuntimeException e){return false;}}
    private static String label(TvInputInfo info,Context c){
        CharSequence custom=null;try{custom=info.loadCustomLabel(c);}catch(RuntimeException ignored){}
        if(custom!=null&&custom.toString().trim().length()>0)return custom.toString().trim();
        CharSequence l=info.loadLabel(c);return l==null?"":l.toString().trim();
    }
    /** "HDMI 2" before "HDMI 10". */
    private static int natural(String a,String b){
        String x=a.replaceAll("\\d+",""),y=b.replaceAll("\\d+","");int c=x.compareToIgnoreCase(y);if(c!=0)return c;
        String p=a.replaceAll("\\D+",""),q=b.replaceAll("\\D+","");
        try{return Long.compare(p.isEmpty()?0:Long.parseLong(p),q.isEmpty()?0:Long.parseLong(q));}catch(NumberFormatException e){return a.compareToIgnoreCase(b);}
    }
    /** What the menu shows for an input: its name, and for a device on a port, the port and whether it is on. */
    static String describe(Input in){
        String state=in.tuner?"":in.state==TvInputManager.INPUT_STATE_CONNECTED?(in.cec?"On":""):in.state==TvInputManager.INPUT_STATE_CONNECTED_STANDBY?"Standby":"Nothing connected";
        String extra=in.cec?in.port:"";
        String detail=extra.isEmpty()?state:state.isEmpty()?extra:extra+" · "+state;
        return detail.isEmpty()?in.name:in.name+"  ·  "+detail;
    }
    static void open(Activity activity,Input in){
        Intent view=new Intent(Intent.ACTION_VIEW,TvContract.buildChannelUriForPassthroughInput(in.id));
        try{activity.startActivity(view);activity.overridePendingTransition(0,0);}
        catch(ActivityNotFoundException e){android.widget.Toast.makeText(activity,"This TV can't switch to that input from here.",android.widget.Toast.LENGTH_SHORT).show();} // no Live TV app answers the link
    }
}
