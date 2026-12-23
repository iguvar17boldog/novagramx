package tw.nekomimi.nekogram.kvarta;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only the public KVARTA stable Releases channel; no silent installation or external keys. */
public final class KvartaUpdateManager {
    private static final AtomicBoolean BUSY=new AtomicBoolean(false);
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final long CHECK_INTERVAL=24*60*60*1000L;
    private static final String PREF="kvarta_updates_v1";
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREF,Context.MODE_PRIVATE);}
    private static boolean visible(Activity a){return a!=null&&!a.isFinishing()&&!a.isDestroyed()&&a.hasWindowFocus();}
    private static boolean alive(Activity a){return a!=null&&!a.isFinishing()&&!a.isDestroyed();}
    private static void toast(Activity a,String text){if(alive(a))Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    private static final class Release {
        final String tag,name,url,hash;final int code;final long size;
        Release(String t,String n,String u,String h,int c,long s){tag=t;name=n;url=u;hash=h;code=c;size=s;}
    }
    public static void foreground(Activity a){
        if(!alive(a)||!prefs(a).getBoolean("automatic",true))return;
        PowerManager pm=(PowerManager)a.getSystemService(Context.POWER_SERVICE);
        if(pm!=null&&pm.isPowerSaveMode())return;
        long now=System.currentTimeMillis(),last=prefs(a).getLong("last_attempt",0);
        if(last>now||now-last>=CHECK_INTERVAL){
            // Avoid a prompt while the main tab is still gaining focus.
            MAIN.postDelayed(()->{if(visible(a)&&prefs(a).getBoolean("automatic",true))check(a,false);},1500);
        }
    }
    public static void open(Activity a){
        if(!alive(a))return;
        boolean on=prefs(a).getBoolean("automatic",true);
        new AlertDialog.Builder(a).setTitle("Оновлення KVARTA")
            .setItems(new String[]{"Перевірити стабільний реліз","Автоперевірка при відкритті: "+(on?"увімкнено":"вимкнено"),"Відкрити GitHub Releases","Відновити встановлення завантаженого APK"},(d,i)->{
                if(i==0)check(a,true);
                else if(i==1){prefs(a).edit().putBoolean("automatic",!on).apply();open(a);}
                else if(i==2){try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(ReleasePolicy.PAGE)));}catch(Exception e){toast(a,"Не знайдено браузера");}}
                else retry(a);
            }).setNegativeButton("Закрити",null).show();
    }
    private static int code(Context c)throws Exception{
        return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionCode;
    }
    private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte v:b)s.append(String.format(java.util.Locale.ROOT,"%02x",v&255));return s.toString();}
    @SuppressWarnings("deprecation")
    private static String signer(PackageInfo p)throws Exception{
        if(p==null)return "";
        android.content.pm.Signature[] sig;
        if(android.os.Build.VERSION.SDK_INT>=28){
            if(p.signingInfo==null)return "";sig=p.signingInfo.getApkContentsSigners();
        }else sig=p.signatures;
        return sig!=null&&sig.length==1?hex(MessageDigest.getInstance("SHA-256").digest(sig[0].toByteArray())):"";
    }
    private static String installedSigner(Context c)throws Exception{
        int flags=android.os.Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        return signer(c.getPackageManager().getPackageInfo(c.getPackageName(),flags));
    }
    @SuppressWarnings("deprecation")
    private static void verifyArchive(Context c,File f,Release r)throws Exception{
        int flags=android.os.Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo info=c.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(),flags);
        if(info==null||!ReleasePolicy.installable(code(c),r.code,info.versionCode,info.packageName,signer(info),installedSigner(c)))
            throw new IOException("APK identity or certificate mismatch");
        if(f.length()!=r.size)throw new IOException("APK size mismatch");
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(f)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
        if(!hex(md.digest()).equalsIgnoreCase(r.hash))throw new IOException("SHA-256 mismatch");
    }
    private static HttpURLConnection connect(String url)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(6000);c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent","KVARTA-NovagramX-Updater");return c;
    }
    private static String readMetadata()throws Exception{
        HttpURLConnection c=connect(ReleasePolicy.API);c.setRequestProperty("Accept","application/vnd.github+json");
        try{
            if(c.getResponseCode()!=200)throw new IOException("Release API unavailable");
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;long until=SystemClock.elapsedRealtime()+30000;
                while((n=in.read(b))!=-1){if(out.size()+n>1048576||SystemClock.elapsedRealtime()>until)throw new IOException("Metadata limit");out.write(b,0,n);}
                return out.toString("UTF-8");
            }
        }finally{c.disconnect();}
    }
    private static Release latest()throws Exception{
        JSONObject j=new JSONObject(readMetadata());
        if(j.optBoolean("draft",true)||j.optBoolean("prerelease",true))throw new IOException("Not stable");
        String tag=j.getString("tag_name");JSONArray rows=j.getJSONArray("assets");
        Release found=null;
        for(int i=0;i<rows.length();i++){
            JSONObject a=rows.getJSONObject(i);String name=a.optString("name"),digest=a.optString("digest"),url=a.optString("browser_download_url");
            long bytes=a.optLong("size",-1);int v=ReleasePolicy.version(tag,name,digest,bytes);
            if(v<0||!ReleasePolicy.initialUrl(tag,name,url))continue;
            if(found!=null)throw new IOException("Ambiguous stable assets");
            found=new Release(tag,name,url,digest.substring(7),v,bytes);
        }
        if(found==null)throw new IOException("No verified stable APK");return found;
    }
    private static void check(Activity a,boolean manual){
        if(!alive(a))return;
        if(!BUSY.compareAndSet(false,true)){if(manual)toast(a,"Перевірка або завантаження вже виконується");return;}
        prefs(a).edit().putLong("last_attempt",System.currentTimeMillis()).apply();
        if(manual)toast(a,"Перевіряю GitHub Releases…");
        new Thread(()->{
            Release release=null;boolean same=false;boolean ok=false;
            try{release=latest();same=release.code<=code(a);ok=true;}catch(Exception ignored){}
            Release r=release;boolean noNew=same,success=ok;
            BUSY.set(false);MAIN.post(()->{
                if(!alive(a)||(!manual&&!visible(a)))return;
                if(!success){if(manual)toast(a,"Не вдалося перевірити стабільний реліз; нічого не встановлено");return;}
                if(noNew){if(manual)toast(a,"Новішого стабільного релізу немає");return;}
                new AlertDialog.Builder(a).setTitle("Доступне оновлення KVARTA")
                    .setMessage(r.tag+" · збірка "+r.code+"\n"+(r.size/1024/1024)+" МіБ. Спочатку контроль SHA-256 і цифрового підпису.")
                    .setNegativeButton("Пізніше",null).setPositiveButton("Завантажити",(d,w)->download(a,r)).show();
            });
        },"kvarta-update-check").start();
    }
    private static File directory(Context c)throws IOException{
        File f=new File(c.getCacheDir(),"kvarta_update");
        if(!f.isDirectory()&&!f.mkdirs())throw new IOException("Cache unavailable");return f;
    }
    private static File obtain(Context c,Release r)throws Exception{
        File dir=directory(c),partial=new File(dir,"candidate.partial.apk"),file=new File(dir,"candidate.apk");
        if(partial.exists()&&!partial.delete())throw new IOException("Old partial");
        if(file.exists()&&!file.delete())throw new IOException("Old APK");
        boolean done=false;
        try{
            URI u=URI.create(r.url);long deadline=SystemClock.elapsedRealtime()+180000;
            for(int hop=0;hop<5;hop++){
                HttpURLConnection conn=connect(u.toString());
                try{
                    int status=conn.getResponseCode();
                    if(status>=300&&status<400){
                        String location=conn.getHeaderField("Location");
                        if(location==null)throw new IOException("Missing redirect");
                        u=u.resolve(location);if(!ReleasePolicy.redirectAllowed(u))throw new IOException("Unsafe redirect");continue;
                    }
                    if(status!=200)throw new IOException("Download HTTP");
                    try(InputStream in=conn.getInputStream();FileOutputStream out=new FileOutputStream(partial)){
                        byte[] b=new byte[65536];long length=0;int n;
                        while((n=in.read(b))!=-1){length+=n;if(length>r.size||length>ReleasePolicy.MAX_APK||SystemClock.elapsedRealtime()>deadline)throw new IOException("Download limit");out.write(b,0,n);}
                        out.getFD().sync();if(length!=r.size)throw new IOException("Incomplete download");
                    }
                    verifyArchive(c,partial,r);
                    if(!partial.renameTo(file))throw new IOException("Finalize APK");
                    done=true;return file;
                }finally{conn.disconnect();}
            }
            throw new IOException("Too many redirects");
        }finally{if(!done)partial.delete();}
    }
    private static void download(Activity a,Release r){
        if(!BUSY.compareAndSet(false,true)){toast(a,"Оновлення вже обробляється");return;}
        toast(a,"Завантаження та перевірка APK…");
        new Thread(()->{
            File f=null;try{f=obtain(a.getApplicationContext(),r);
                prefs(a).edit().putInt("download_code",r.code).putLong("download_size",r.size).putString("download_hash",r.hash).apply();
            }catch(Exception ignored){}
            File verified=f;BUSY.set(false);MAIN.post(()->{
                if(!alive(a))return;
                if(verified==null){toast(a,"Завантаження або перевірка не пройшли. APK не встановлено");return;}
                if(!visible(a)){toast(a,"APK перевірено; відкрийте Оновлення KVARTA для встановлення");return;}
                askInstall(a,verified,r);
            });
        },"kvarta-update-download").start();
    }
    private static void retry(Activity a){
        if(!BUSY.compareAndSet(false,true)){toast(a,"Зачекайте завершення оновлення");return;}
        new Thread(()->{
            File verified=null;Release cached=null;try{
                SharedPreferences p=prefs(a);File f=new File(directory(a),"candidate.apk");
                Release r=new Release("","","",p.getString("download_hash",""),p.getInt("download_code",-1),p.getLong("download_size",-1));
                verifyArchive(a,f,r);verified=f;cached=r;
            }catch(Exception ignored){}
            File f=verified;Release r=cached;BUSY.set(false);MAIN.post(()->{if(f==null)toast(a,"Немає перевіреного нового APK");else if(alive(a))askInstall(a,f,r);});
        },"kvarta-update-recheck").start();
    }
    private static void askInstall(Activity a,File f,Release r){
        new AlertDialog.Builder(a).setTitle("APK перевірено")
            .setMessage("SHA-256, ідентифікатор пакета, версія та підпис KVARTA збігаються. Android попросить підтвердження встановлення. Дані не очищуються.")
            .setNegativeButton("Пізніше",null).setPositiveButton("Встановити",(d,w)->reverifyInstall(a,f,r)).show();
    }
    private static void reverifyInstall(Activity a,File f,Release r){
        if(!BUSY.compareAndSet(false,true)){toast(a,"Зачекайте завершення оновлення");return;}
        new Thread(()->{
            boolean valid=false;try{verifyArchive(a,f,r);valid=true;}catch(Exception ignored){}
            boolean ok=valid;
            MAIN.post(()->{try{if(!alive(a))return;if(ok&&visible(a))install(a,f);else toast(a,"Повторна перевірка або видимість не підтверджені");}finally{BUSY.set(false);}});
        },"kvarta-update-final-verify").start();
    }
    private static void install(Activity a,File f){
        try{
            if(!a.getPackageManager().canRequestPackageInstalls()){
                a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));
                toast(a,"Після дозволу поверніться до Оновлення KVARTA → Відновити встановлення");return;
            }
            Uri uri=FileProvider.getUriForFile(a,a.getPackageName()+".kvarta_files",f);
            Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);i.setClipData(ClipData.newRawUri("KVARTA APK",uri));a.startActivity(i);
        }catch(Exception e){toast(a,"Системний встановлювач недоступний");}
    }
}
