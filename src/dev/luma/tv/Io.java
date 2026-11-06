package dev.luma.tv;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Network and disk work for Home (weather, Continue Watching, places), kept away from the launcher's own loader, which
 *  decodes wallpapers and apps. */
final class Io {
    static final ExecutorService POOL=Executors.newFixedThreadPool(2,r->{Thread t=new Thread(r,"Luma background");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY+1);return t;});
    private Io(){}
}
