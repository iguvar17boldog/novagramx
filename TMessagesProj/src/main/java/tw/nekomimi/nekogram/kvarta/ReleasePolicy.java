package tw.nekomimi.nekogram.kvarta;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Pure, fail-closed policy shared by UI, downloader and regression tests. */
public final class ReleasePolicy {
    public static final String PACKAGE = "nu.gpu.nagram";
    public static final String CERT = "8ddb5aadd50349e301ea1ba1f18e09351556c580367c03a91e9fc887b5682be6";
    public static final String REPO = "iguvar17boldog/novagramx";
    public static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String PAGE = "https://github.com/" + REPO + "/releases";
    public static final long MAX_APK = 150L * 1024 * 1024;
    private static final Pattern TAG = Pattern.compile("kvarta-r([0-9]+\\.[0-9]+)-stable");
    private static final Pattern ASSET = Pattern.compile("NagramX-v[0-9.]+-KVARTA-R([0-9]+\\.[0-9]+)(?:-RC[0-9]+)?-[0-9a-f]{7,40}(?:\\(([0-9]{1,9})\\)|\\.([0-9]{1,9})\\.)-arm64-v8a\\.apk");
    public static int version(String tag, String name, String digest, long size) {
        if(tag==null||name==null||digest==null||size<=0||size>MAX_APK)return -1;
        var t=TAG.matcher(tag); var a=ASSET.matcher(name);
        if(!t.matches()||!a.matches()||!t.group(1).equals(a.group(1))||!digest.matches("sha256:[0-9a-fA-F]{64}"))return -1;
        try { int n=Integer.parseInt(a.group(2)!=null?a.group(2):a.group(3));return n>0?n:-1; }catch(NumberFormatException e){return -1;}
    }
    public static boolean initialUrl(String tag,String name,String url) {
        try{
            URI u=URI.create(url);
            return safe(u)&&"github.com".equalsIgnoreCase(u.getHost())&&u.getRawQuery()==null&&
                ("/"+REPO+"/releases/download/"+tag+"/"+name).equals(u.getPath());
        }catch(Exception e){return false;}
    }
    private static boolean safe(URI u){
        return "https".equalsIgnoreCase(u.getScheme())&&u.getHost()!=null&&u.getUserInfo()==null&&
            (u.getPort()==-1||u.getPort()==443)&&u.getFragment()==null;
    }
    public static boolean redirectAllowed(URI u){
        if(!safe(u))return false;
        String host=u.getHost().toLowerCase(Locale.ROOT);
        return host.equals("release-assets.githubusercontent.com")||host.equals("objects.githubusercontent.com")||
            (host.equals("github.com")&&u.getPath().startsWith("/"+REPO+"/releases/download/"));
    }
    public static boolean installable(int installed,int candidate,int actual,String pkg,String signing,String installedSigning){
        return candidate>installed&&actual==candidate&&PACKAGE.equals(pkg)&&CERT.equals(signing)&&CERT.equals(installedSigning);
    }
    private ReleasePolicy(){}
}
