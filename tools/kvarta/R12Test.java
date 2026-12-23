package tw.nekomimi.nekogram.kvarta;
import java.net.URI;
public final class R12Test {
    private static int checks=0;
    private static void check(boolean b){checks++;if(!b)throw new AssertionError("Check "+checks);}
    public static void main(String[] args){
        String tag="kvarta-r1.2-stable",name="NagramX-v12.9.2-KVARTA-R1.2-RC1-abcdef0(1262)-arm64-v8a.apk",digest="sha256:"+"a".repeat(64);
        check(ReleasePolicy.version(tag,name,digest,42)==1262);
        check(ReleasePolicy.version(tag,name.replace("(1262)",".1262."),digest,42)==1262);
        check(ReleasePolicy.version(tag,name.replace("arm64-v8a","x86"),digest,42)==-1);
        check(ReleasePolicy.version("kvarta-r1.3-stable",name,digest,42)==-1);
        check(ReleasePolicy.version("kvarta-r1.2-rc1",name,digest,42)==-1);
        check(ReleasePolicy.version(tag,name,"bad",42)==-1);
        check(ReleasePolicy.version(tag,name,digest,ReleasePolicy.MAX_APK+1)==-1);
        String url="https://github.com/"+ReleasePolicy.REPO+"/releases/download/"+tag+"/"+name;
        check(ReleasePolicy.initialUrl(tag,name,url));
        check(!ReleasePolicy.initialUrl(tag,name,url.replace("github.com","github.com.evil.com")));
        check(!ReleasePolicy.initialUrl(tag,name,url.replace("https:","http:")));
        check(!ReleasePolicy.initialUrl(tag,name,url+"?token=bad"));
        check(ReleasePolicy.redirectAllowed(URI.create("https://release-assets.githubusercontent.com/x?sig=abc")));
        check(!ReleasePolicy.redirectAllowed(URI.create("https://release-assets.githubusercontent.com.evil/x")));
        check(!ReleasePolicy.redirectAllowed(URI.create("https://user@release-assets.githubusercontent.com/x")));
        String cert=ReleasePolicy.CERT;
        check(ReleasePolicy.installable(1261,1262,1262,ReleasePolicy.PACKAGE,cert,cert));
        check(!ReleasePolicy.installable(1262,1262,1262,ReleasePolicy.PACKAGE,cert,cert));
        check(!ReleasePolicy.installable(1263,1262,1262,ReleasePolicy.PACKAGE,cert,cert));
        check(!ReleasePolicy.installable(1261,1262,1261,ReleasePolicy.PACKAGE,cert,cert));
        check(!ReleasePolicy.installable(1261,1262,1262,"other",cert,cert));
        check(!ReleasePolicy.installable(1261,1262,1262,ReleasePolicy.PACKAGE,"wrong",cert));
        check(!ReleasePolicy.installable(1261,1262,1262,ReleasePolicy.PACKAGE,cert,"wrong"));
        var p=new FeedIndex.Post(123,42,1234,"source","Investment and bond liquidity in AI data centres",false);
        var protectedP=new FeedIndex.Post(123,43,1234,"source","AI investment",true);
        check(IntelligenceIndex.classify(p).containsKey("capital_finance"));
        check(IntelligenceIndex.classify(p).containsKey("ai_technology"));
        check(IntelligenceIndex.score(p,"інвестиції")>0);
        check(IntelligenceIndex.score(p,"Anleihe")>0);
        check(IntelligenceIndex.classify(protectedP).isEmpty());
        check(IntelligenceIndex.score(protectedP,"investment")==0);
        check(IntelligenceIndex.classify(new FeedIndex.Post(1,1,1,"x","chair",false)).isEmpty());
        check(ResourcePolicy.effective(0,false,true,true)==0);
        check(ResourcePolicy.effective(0,true,true,false)==2);
        check(ResourcePolicy.effective(0,true,false,true)==1);
        check(ResourcePolicy.effective(3,true,false,false)==3);
        check(!ResourcePolicy.autoRefresh(3));
        check(ResourcePolicy.reduceMedia(2)&&!ResourcePolicy.reduceMedia(1));
        check(ResourcePolicy.interval(2)>ResourcePolicy.interval(0)&&ResourcePolicy.batch(2)<ResourcePolicy.batch(0));
        System.out.println("R1.2 regression assertions: "+checks+" passed");
    }
}
