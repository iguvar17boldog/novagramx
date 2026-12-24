package tw.nekomimi.nekogram.kvarta.hub;

import android.app.*;
import android.content.*;
import android.os.*;
import android.service.notification.*;
import java.util.*;

/** Only the user's explicit notification permission and source toggles enable collection. */
public final class HubListener extends NotificationListenerService {
    static final HubIndex INDEX=new HubIndex();
    private static HubListener live;
    private final Map<String,StatusBarNotification> active=new HashMap<>();
    static boolean enabled(Context c){return c.getSharedPreferences("kvarta_hub",0).getBoolean("enabled",false);}
    static boolean source(Context c,String p){return enabled(c)&&HubIndex.allowed(p)&&c.getSharedPreferences("kvarta_hub",0).getBoolean(HubIndex.brand(p),true);}
    static boolean connected(){return live!=null;}
    @Override public void onListenerConnected(){live=this;refresh();}
    @Override public void onListenerDisconnected(){if(live==this){live=null;INDEX.clear();}active.clear();}
    @Override public void onDestroy(){if(live==this){live=null;INDEX.clear();}active.clear();super.onDestroy();}
    private void refresh(){
        if(!enabled(this)){active.clear();INDEX.clear();return;}
        // Reconcile only after a successful read; do not erase state on a temporary binder failure.
        try {
            StatusBarNotification[] items=getActiveNotifications();
            if(items==null)return;
            Set<String> keys=new HashSet<>();
            for(StatusBarNotification n:items){if(accept(n)){keys.add(n.getKey());ingest(n);}}
            active.keySet().retainAll(keys);INDEX.retain(keys);
        } catch(RuntimeException ignored){}
    }
    static void sync(){if(live!=null)live.refresh();else INDEX.clear();}
    static void stopped(){if(live!=null)live.active.clear();INDEX.clear();}
    private boolean accept(StatusBarNotification n){
        if(n==null||!source(this,n.getPackageName()))return false;
        Notification x=n.getNotification();
        return x!=null&&(x.flags&(Notification.FLAG_GROUP_SUMMARY|Notification.FLAG_ONGOING_EVENT))==0;
    }
    private void ingest(StatusBarNotification n){
        Bundle b=n.getNotification().extras;
        if(b==null){active.remove(n.getKey());INDEX.removed(n.getKey());return;}
        CharSequence t=b.getCharSequence(Notification.EXTRA_TITLE),v=b.getCharSequence(Notification.EXTRA_TEXT);
        String body=v==null?"":v.toString();
        boolean restricted=n.getNotification().visibility==Notification.VISIBILITY_SECRET || HubIndex.hidden(body) || (t!=null&&!t.toString().trim().isEmpty()&&HubIndex.hidden(t.toString()));
        // Never recover a redacted body from other extras or a different notification source.
        active.put(n.getKey(),n);
        INDEX.put(new HubIndex.Entry(n.getKey(),n.getPackageName(),t==null?HubIndex.brand(n.getPackageName()):t.toString(),body,n.getPostTime(),restricted,false),System.currentTimeMillis());
        // Bound retained capability tokens to the indexed/hidden window. Reconciliation rebuilds active records.
        if(active.size()>HubIndex.LIMIT*2){Iterator<String> it=active.keySet().iterator();while(active.size()>HubIndex.LIMIT*2&&it.hasNext()){String k=it.next();if(INDEX.get(k)==null)it.remove();}}
    }
    @Override public void onNotificationPosted(StatusBarNotification n){if(accept(n))ingest(n);else if(n!=null){active.remove(n.getKey());INDEX.removed(n.getKey());}}
    @Override public void onNotificationRemoved(StatusBarNotification n){if(n!=null){active.remove(n.getKey());INDEX.removed(n.getKey());}}
    private static StatusBarNotification current(String key){if(live==null||!enabled(live))return null;StatusBarNotification n=live.active.get(key);return n!=null&&source(live,n.getPackageName())?n:null;}
    static boolean canOpen(String key){StatusBarNotification n=current(key);return n!=null&&n.getNotification().contentIntent!=null;}
    static boolean open(Activity activity,String key){
        StatusBarNotification n=current(key);
        if(n==null||activity==null||activity.isFinishing())return false;
        PendingIntent p=n.getNotification().contentIntent;
        if(p==null)return false;
        try {
            if(Build.VERSION.SDK_INT>=34){
                ActivityOptions opts=ActivityOptions.makeBasic();
                opts.setPendingIntentBackgroundActivityStartMode(Build.VERSION.SDK_INT>=36?
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE:ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                p.send(activity,0,null,null,null,null,opts.toBundle());
            }else p.send(activity,0,null);
            return true; // dispatched, not proof that source app opened
        }catch(Exception e){return false;}
    }
    static Notification.Action replyAction(String key){
        HubIndex.Entry e=INDEX.get(key);
        StatusBarNotification n=current(key);
        if(e==null||e.redacted||n==null)return null;
        Notification.Action[] actions=n.getNotification().actions;
        if(actions==null)return null;
        for(Notification.Action a:actions){
            if(a==null||a.actionIntent==null||a.getRemoteInputs()==null)continue;
            for(RemoteInput r:a.getRemoteInputs())if(r.getAllowFreeFormInput())return a;
        }
        return null;
    }
    static boolean reply(Context c,String key,String text){
        Notification.Action a=replyAction(key);if(a==null||text==null||text.trim().isEmpty())return false;
        try{
            Bundle b=new Bundle();
            for(RemoteInput r:a.getRemoteInputs())if(r.getAllowFreeFormInput())b.putCharSequence(r.getResultKey(),text);
            Intent i=new Intent();RemoteInput.addResultsToIntent(a.getRemoteInputs(),i,b);a.actionIntent.send(c,0,i);return true;
        }catch(Exception e){return false;}
    }
    static boolean dismiss(String key){
        if(current(key)==null||live==null)return false;
        try{live.cancelNotification(key);return true;}catch(RuntimeException e){return false;}
    }
}
