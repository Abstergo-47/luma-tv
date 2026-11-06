package dev.luma.tv;

import android.app.*;
import android.graphics.*;
import android.view.*;

/** An app card's picture: the app's banner (or its icon on its colour) with a soft light finish, on rounded corners. */
final class Art extends View {
    final MainActivity activity=(MainActivity)getContext(); // set by the View constructor, before any field below
    final App app; final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    final RectF bounds=new RectF();Shader finish;
    Art(MainActivity activity,App app) {super(activity);this.app=app;}
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
        finish=new LinearGradient(0,0,0,h,new int[]{0x20FFFFFF,0x00FFFFFF,0x14000000},new float[]{0,.46f,1},Shader.TileMode.CLAMP);
    }
    @Override protected void onDraw(Canvas c) {
        float w=getWidth(),h=getHeight();
        bounds.set(0,0,w,h);
        p.setColor(app.color);p.setShader(null);c.drawRoundRect(bounds,activity.px(MainActivity.CARD_RADIUS),activity.px(MainActivity.CARD_RADIUS),p);
        // The app's own banner (what Android TV shows) or, without one, its icon: nothing redrawn.
        if(app.banner!=null) {
            float fit=Math.min(w/app.banner.getWidth(),h/app.banner.getHeight()),fill=Math.max(w/app.banner.getWidth(),h/app.banner.getHeight());
            float ratio=fill/fit<1.15f?fill:fit; // a 16:9 banner fills the card edge to edge; an odd shape is kept whole
            float bw=app.banner.getWidth()*ratio,bh=app.banner.getHeight()*ratio;
            bounds.set((w-bw)/2,(h-bh)/2,(w+bw)/2,(h+bh)/2);p.setAlpha(255);c.drawBitmap(app.banner,null,bounds,p);
        } else drawIcon(c,app.icon,48);
        p.setShader(finish);
        bounds.set(0,0,w,h);c.drawRoundRect(bounds,activity.px(MainActivity.CARD_RADIUS),activity.px(MainActivity.CARD_RADIUS),p);p.setShader(null);
    }
    void drawIcon(Canvas c,Bitmap icon,float size) {float s=activity.px(size);bounds.set((getWidth()-s)/2,(getHeight()-s)/2,(getWidth()+s)/2,(getHeight()+s)/2);p.setAlpha(255);c.drawBitmap(icon,null,bounds,p);}
}
