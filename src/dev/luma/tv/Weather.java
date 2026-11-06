package dev.luma.tv;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.JSONObject;

/** The temperature where the TV is, for the line under the clock: the city's name and the degrees, nothing else. The place
 *  comes from Places (the city of the TV's internet connection, the time zone's main city, or one picked in Settings), so no
 *  location permission is needed. The forecast service is Open-Meteo (open-meteo.com, free, no account or key); the request
 *  carries only the city's rounded coordinates. The last reading is kept, so Home shows it at once and offline. */
final class Weather {
    static final long FRESH=30*60000L;
    private Weather(){}

    static final class Reading{String temp,city;int code;boolean day;}
    /** The last reading for the current place and unit, or null when there is none. */
    static Reading read(Context c,SharedPreferences prefs){
        Places.Place place=Places.current(c,prefs);
        if(!key(prefs,place).equals(prefs.getString("wx_key","")))return null;
        Reading r=new Reading();r.temp=prefs.getString("wx_temp","");r.city=prefs.getString("wx_city","");r.code=prefs.getInt("wx_code",0);r.day=prefs.getBoolean("wx_day",true);
        return r.temp.isEmpty()||r.city.isEmpty()?null:r;
    }
    static boolean stale(Context c,SharedPreferences prefs){return read(c,prefs)==null||System.currentTimeMillis()-prefs.getLong("wx_at",0)>=FRESH||Places.due(prefs);}

    /** Reads the temperature now. Blocks: call it off the main thread. Returns true when the line changed. */
    static boolean refresh(Context c,SharedPreferences prefs){
        Places.locate(prefs); // the automatic city first, at most twice a day
        Places.Place place=Places.current(c,prefs);if(place==null){android.util.Log.w("Luma","weather: no place");return false;}
        String key=key(prefs,place);boolean f=key.endsWith("F");
        try{
            JSONObject result=new JSONObject(Places.get(String.format(Locale.US,"https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code,is_day%s",
                place.lat,place.lon,f?"&temperature_unit=fahrenheit":"")));
            JSONObject now=result.getJSONObject("current");
            String temp=Math.round(now.getDouble("temperature_2m"))+"°";
            boolean changed=!temp.equals(prefs.getString("wx_temp",""))||!place.name.equals(prefs.getString("wx_city",""))||now.optInt("weather_code")!=prefs.getInt("wx_code",-1);
            prefs.edit().putString("wx_temp",temp).putString("wx_city",place.name).putInt("wx_code",now.optInt("weather_code")).putBoolean("wx_day",now.optInt("is_day",1)==1)
                .putString("wx_key",key).putLong("wx_at",System.currentTimeMillis()).apply();
            return changed;
        }catch(Exception e){android.util.Log.w("Luma","weather: "+e);return false;}
    }
    private static String key(SharedPreferences prefs,Places.Place p){return (p==null?"?":String.format(Locale.US,"%.2f,%.2f",p.lat,p.lon))+(fahrenheit(prefs,p)?"F":"C");}
    static boolean fahrenheit(SharedPreferences prefs,Places.Place place){
        if(place!=null&&!place.country.isEmpty())return Arrays.asList("US","PR","GU","VI","AS","MP","LR","FM","MH","PW","BS","BZ","KY").contains(place.country);
        // By the TV's time zone, not its language: many TVs outside the US run in US English.
        String zone=TimeZone.getDefault().getID();
        if(zone.startsWith("US/")||zone.equals("Pacific/Honolulu")||zone.startsWith("America/Indiana/")||zone.startsWith("America/Kentucky/")||zone.startsWith("America/North_Dakota/"))return true;
        return zone.startsWith("America/")&&Arrays.asList("New_York","Chicago","Denver","Los_Angeles","Phoenix","Anchorage","Adak","Boise","Detroit","Juneau","Menominee","Metlakatla","Nome","Sitka","Yakutat").contains(zone.substring(zone.lastIndexOf('/')+1));
    }
}
