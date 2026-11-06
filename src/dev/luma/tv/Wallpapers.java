package dev.luma.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Wallpapers that come from the internet, only when someone chooses them: a folder of still photos on GitHub (listed and
 *  downloaded one at a time, each checked against its published hash) and Bing's picture of the day. Nothing is fetched until
 *  the wallpaper picker is opened, and a picture that is on the TV stays there when the network is gone. */
final class Wallpapers {
    static final String REPO="Abstergo-47/luma-tv", // this project's own wallpapers/ folder
        LISTING="https://api.github.com/repos/"+REPO+"/contents/wallpapers?ref=main",
        RAW="https://raw.githubusercontent.com/"+REPO+"/main/wallpapers/";
    static final String BING="bing";
    /** The photos keep the picker's list stable: the order GitHub lists them in (their file names start with a number). */
    static final class Photo {
        final String file;final long size;final String sha;
        Photo(String file,long size,String sha){this.file=file;this.size=size;this.sha=sha;}
        /** "01_Alpine_Dawn.webp" shows as "Alpine Dawn". */
        String name(){return nameOf(file);}
        String key(){return "pack:"+file;}
    }
    static String nameOf(String file){return file.replaceFirst("\\.[A-Za-z0-9]+$","").replaceFirst("^\\d+[_-]","").replace('_',' ').replace('-',' ');}
    static File dir(Context c){File d=new File(c.getFilesDir(),"wallpapers");d.mkdirs();return d;}
    static File bingFile(Context c){return new File(c.getFilesDir(),"bing.jpg");}
    static boolean validName(String n){return n.matches("[A-Za-z0-9][A-Za-z0-9_-]*\\.webp");}

    /** The photos downloaded earlier, listed from the folder, so the picker still has them offline. */
    static ArrayList<Photo> onDisk(Context c){
        ArrayList<Photo> out=new ArrayList<>();File[] files=dir(c).listFiles();if(files==null)return out;
        Arrays.sort(files);for(File f:files)if(f.isFile()&&validName(f.getName()))out.add(new Photo(f.getName(),f.length(),""));
        return out;
    }
    /** The photos GitHub lists now. Blocks: call off the main thread. Empty when the network fails. */
    static ArrayList<Photo> listing(){
        ArrayList<Photo> out=new ArrayList<>();
        try{
            JSONArray entries=new JSONArray(new String(read(open(LISTING),1_000_000),"UTF-8"));
            for(int i=0;i<entries.length();i++){
                JSONObject e=entries.getJSONObject(i);String file=e.getString("name");
                if(!"file".equals(e.optString("type"))||!validName(file)||e.getLong("size")>50_000_000)continue;
                out.add(new Photo(file,e.getLong("size"),e.getString("sha")));
            }
        }catch(Exception ignored){}
        Collections.sort(out,(a,b)->a.file.compareTo(b.file));
        return out;
    }
    /** Downloads one photo, replacing the file only when its size and Git hash match what GitHub published. Blocks. */
    static boolean download(Context c,Photo p){
        File part=new File(dir(c),"."+p.file+".part"),dest=new File(dir(c),p.file);
        try{
            byte[] data=read(open(RAW+p.file+"?v="+p.sha),p.size+1);
            if(data.length!=p.size||data.length<12||!new String(data,0,4,"US-ASCII").equals("RIFF")||!new String(data,8,4,"US-ASCII").equals("WEBP"))return false;
            MessageDigest d=MessageDigest.getInstance("SHA-1");d.update(("blob "+data.length+"\0").getBytes("UTF-8"));
            StringBuilder hex=new StringBuilder();for(byte b:d.digest(data))hex.append(String.format(Locale.ROOT,"%02x",b));
            if(!hex.toString().equals(p.sha))return false;
            try(FileOutputStream out=new FileOutputStream(part)){out.write(data);}
            return part.renameTo(dest);
        }catch(Exception e){return false;}finally{part.delete();}
    }
    /** Looks up Bing's picture of the day if it has not changed today, and keeps one JPEG on disk. Returns true when a new
     *  picture was stored. Blocks. Bing's address is not documented and may stop working: the last picture then stays. */
    static boolean refreshBing(Context c,SharedPreferences prefs,boolean force){
        long today=System.currentTimeMillis()/86_400_000L,now=System.currentTimeMillis();
        boolean have=bingFile(c).isFile();
        if(!force&&have&&(prefs.getLong("bing_day",0)==today||now-prefs.getLong("bing_try",0)<3_600_000L))return false;
        prefs.edit().putLong("bing_try",now).apply();
        File part=new File(c.getFilesDir(),"bing.part");
        try{
            Locale l=Locale.getDefault();String market=l.getCountry().isEmpty()?"en-US":l.getLanguage()+"-"+l.getCountry();
            JSONObject image=new JSONObject(new String(read(open("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&uhd=1&uhdwidth=1920&uhdheight=1080&mkt="+market),200_000),"UTF-8"))
                .getJSONArray("images").getJSONObject(0);
            String path=image.getString("url"),hash=image.getString("hsh");
            if(!path.startsWith("/"))return false; // it is added to the bing.com host
            if(hash.equals(prefs.getString("bing_hash",null))&&have){prefs.edit().putLong("bing_day",today).apply();return false;}
            byte[] data=read(open("https://www.bing.com"+path),12_000_000);
            BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,bounds);
            if(bounds.outWidth<=0)return false; // not a picture
            try(FileOutputStream out=new FileOutputStream(part)){out.write(data);}
            if(!part.renameTo(bingFile(c)))return false;
            prefs.edit().putLong("bing_day",today).putString("bing_hash",hash).apply();
            return true;
        }catch(Exception e){return false;}finally{part.delete();}
    }
    /** A wallpaper file scaled down to about the screen: a 4K photo would cost four times the memory and show no more. */
    static Bitmap decode(File file,int width){
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getPath(),o);
        if(o.outWidth<=0)return null;
        int sample=1;while(o.outWidth/(sample*2)>=width)sample*=2;
        o=new BitmapFactory.Options();o.inSampleSize=sample;o.inPreferredConfig=Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(file.getPath(),o);
    }
    private static HttpURLConnection open(String url)throws IOException{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(8000);c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent","Luma-TV");c.setRequestProperty("Accept","*/*");
        if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
        return c;
    }
    private static byte[] read(HttpURLConnection c,long limit)throws IOException{
        try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[16384];int n;
            while((n=in.read(buf))>0){out.write(buf,0,n);if(out.size()>limit)throw new IOException("too large");}
            return out.toByteArray();
        }finally{c.disconnect();}
    }
}
