package tw.nekomimi.nekogram.kvarta.hub;

import java.util.*;

/** Device-level, session-only index. No message contents are written to disk. */
public final class HubIndex {
    public static final int LIMIT=200;
    private static final long TTL=7L*24*60*60*1000;
    public static String brand(String p) {
        if ("com.viber.voip".equals(p)) return "Viber";
        if ("com.whatsapp".equals(p)||"com.whatsapp.w4b".equals(p)) return "WhatsApp";
        return "";
    }
    public static boolean allowed(String p){return !brand(p).isEmpty();}
    public static String limit(String s,int n){return s==null?"":s.length()>n?s.substring(0,n):s;}
    public static boolean hidden(String s){
        String t=s==null?"":s.trim().toLowerCase(Locale.ROOT);
        return t.isEmpty()||t.contains("sensitive data hidden")||t.contains("sensitive notification content hidden")
                ||t.contains("конфіденційні дані приховано")||t.contains("конфіденційний вміст приховано")
                ||t.contains("конфиденциальные данные скрыты");
    }
    public static final class Entry {
        public final String key,pkg,title,body;
        public final long time;
        public final boolean redacted,star;
        public Entry(String k,String p,String t,String b,long time,boolean redacted,boolean star){
            key=k;pkg=p;title=redacted?brand(p):limit(t,180);body=redacted?"":limit(b,4000);this.time=time;this.redacted=redacted;this.star=star;
        }
        Entry withStar(boolean s){return new Entry(key,pkg,title,body,time,redacted,s);}
    }
    private final LinkedHashMap<String,Entry> visible=new LinkedHashMap<>();
    // Suppress an explicitly removed notification until it actually changes or leaves the shade.
    private final LinkedHashMap<String,Entry> suppressed=new LinkedHashMap<>();
    private long revision;
    private static boolean same(Entry a,Entry b){
        return a!=null&&b!=null&&a.time==b.time&&a.redacted==b.redacted&&a.pkg.equals(b.pkg)&&a.title.equals(b.title)&&a.body.equals(b.body);
    }
    public synchronized void put(Entry e,long now){
        if(e==null||!allowed(e.pkg)||e.key==null||e.time<=0||e.time>now||now-e.time>TTL)return;
        Entry h=suppressed.get(e.key);
        if(same(h,e))return;
        suppressed.remove(e.key);
        Entry old=visible.get(e.key);
        if(same(old,e))return;
        if(old!=null)e=e.withStar(old.star);
        visible.remove(e.key);visible.put(e.key,e);revision++;
        trim(now);
    }
    private void trim(long now){
        int before=visible.size();
        visible.values().removeIf(e->now-e.time>TTL);
        suppressed.values().removeIf(e->now-e.time>TTL);
        while(visible.size()>LIMIT)visible.remove(visible.keySet().iterator().next());
        while(suppressed.size()>LIMIT)suppressed.remove(suppressed.keySet().iterator().next());
        if(before!=visible.size())revision++;
    }
    public synchronized List<Entry> list(long now,String filter,String query,boolean starred){
        trim(now);
        List<Entry> out=new ArrayList<>();
        String q=query==null?"":query.trim().toLowerCase(Locale.ROOT);
        for(Entry e:visible.values()){
            if(starred&&!e.star)continue;
            if(filter!=null&&!filter.isEmpty()&&!brand(e.pkg).equals(filter))continue;
            if(!(e.title+" "+e.body).toLowerCase(Locale.ROOT).contains(q))continue;
            out.add(e);
        }
        out.sort((a,b)->{int c=Boolean.compare(b.star,a.star);return c!=0?c:Long.compare(b.time,a.time);});
        return out;
    }
    public synchronized Entry get(String key){return visible.get(key);}
    public synchronized void star(String key){Entry e=visible.get(key);if(e!=null){visible.put(key,e.withStar(!e.star));revision++;}}
    public synchronized Entry hide(String key){Entry e=visible.remove(key);if(e!=null){suppressed.put(key,e);while(suppressed.size()>LIMIT)suppressed.remove(suppressed.keySet().iterator().next());revision++;}return e;}
    public synchronized boolean undo(Entry e){if(e==null||!same(suppressed.get(e.key),e)||visible.containsKey(e.key))return false;suppressed.remove(e.key);visible.put(e.key,e);while(visible.size()>LIMIT)visible.remove(visible.keySet().iterator().next());revision++;return true;}
    public synchronized void removed(String key){if(visible.remove(key)!=null)revision++;suppressed.remove(key);}
    public synchronized void retain(Set<String> keys){int n=visible.size();visible.keySet().retainAll(keys);suppressed.keySet().retainAll(keys);if(n!=visible.size())revision++;}
    public synchronized void clear(){visible.clear();suppressed.clear();revision++;}
    public synchronized int size(long now){trim(now);return visible.size();}
    public synchronized long revision(){return revision;}
}
