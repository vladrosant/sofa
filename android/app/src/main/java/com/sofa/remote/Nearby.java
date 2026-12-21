package com.sofa.remote;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;

final class Nearby implements NsdManager.DiscoveryListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private final NsdManager nsd;
    private final BiConsumer<String,String> found;
    private final String expected;
    private boolean stopped, resolving;

    Nearby(NsdManager manager, String expected, BiConsumer<String,String> found) {
        this.nsd=manager;
        this.expected=expected;
        this.found=found;
    }
    void start(){
        try { nsd.discoverServices("_sofa-pc._tcp.",NsdManager.PROTOCOL_DNS_SD,this); }
        catch(RuntimeException e){stop();}
    }
    void stop(){
        if(stopped)return;
        stopped=true;
        queue.clear();
        try{nsd.stopServiceDiscovery(this);}catch(RuntimeException ignored){}
    }
    public void onDiscoveryStarted(String type){}
    public void onDiscoveryStopped(String type){}
    public void onStartDiscoveryFailed(String type,int error){main.post(this::stop);}
    public void onStopDiscoveryFailed(String type,int error){}
    public void onServiceLost(NsdServiceInfo info){}
    public void onServiceFound(NsdServiceInfo info){
        main.post(()->{
            String name=info.getServiceName();
            if(stopped || !name.matches("Sofa-[A-F0-9]{16}") ||
               (!expected.isEmpty() && !expected.equals(name)) || queue.size()>=12)return;
            queue.add(info);
            next();
        });
    }
    private void next(){
        if(stopped || resolving || queue.isEmpty())return;
        resolving=true;
        try {
            nsd.resolveService(queue.remove(),new NsdManager.ResolveListener(){
                public void onResolveFailed(NsdServiceInfo info,int error){
                    main.post(()->{resolving=false;next();});
                }
                public void onServiceResolved(NsdServiceInfo info){
                    main.post(()->{
                        resolving=false;
                        if(stopped)return;
                        List<InetAddress> addresses=Build.VERSION.SDK_INT>=34 ?
                            info.getHostAddresses():Collections.singletonList(info.getHost());
                        for(InetAddress a:addresses){
                            if(info.getPort()==8765 && a instanceof Inet4Address && a.isSiteLocalAddress()){
                                found.accept(info.getServiceName(),a.getHostAddress());
                                break;
                            }
                        }
                        next();
                    });
                }
            });
        } catch(RuntimeException e){resolving=false;next();}
    }
}
