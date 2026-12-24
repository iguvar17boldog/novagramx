package tw.nekomimi.nekogram.kvarta.hub;
import java.util.*;
public class HubIndexTest {
    private static int total;
    private static void check(boolean ok){total++;if(!ok)throw new AssertionError("case "+total);}
    private static final long NOW=1760000000000L;
    private static HubIndex.Entry e(String k,String p,String b,long t){return new HubIndex.Entry(k,p,"Name",b,t,HubIndex.hidden(b),false);}
    private static List<HubIndex.Entry> list(HubIndex i){return i.list(NOW,"","",false);}
    public static void main(String[] args){
        String vb="com.viber.voip",wa="com.whatsapp";
        check(HubIndex.allowed(vb));check(HubIndex.allowed(wa));check(HubIndex.allowed("com.whatsapp.w4b"));
        check(!HubIndex.allowed("nu.gpu.nagram"));check(!HubIndex.allowed("com.bank"));check(!HubIndex.allowed("com.whatsapp.fake"));check(!HubIndex.allowed(null));
        check(HubIndex.hidden("Sensitive data hidden"));check(HubIndex.hidden(" "));check(!HubIndex.hidden("Привіт"));
        HubIndex i=new HubIndex();i.put(e("a",vb,"Привіт",NOW-100),NOW);i.put(e("b",wa,"Hello",NOW),NOW);
        check(list(i).size()==2);check(list(i).get(0).key.equals("b"));check(i.list(NOW,"Viber","",false).size()==1);
        check(i.list(NOW,"","ПРИВІТ",false).size()==1);check(i.list(NOW,"","no match",false).isEmpty());
        i.star("a");check(list(i).get(0).key.equals("a"));check(i.list(NOW,"","",true).size()==1);
        HubIndex.Entry old=i.hide("a");check(list(i).size()==1);i.put(e("a",vb,"Привіт",NOW-100),NOW);check(list(i).size()==1);check(i.undo(old));check(list(i).size()==2);check(i.get("a").star);
        old=i.hide("a");i.put(e("a",vb,"Нове",NOW),NOW);check(i.get("a").body.equals("Нове"));check(!i.undo(old));
        old=i.hide("a");i.removed("a");check(!i.undo(old));
        i.put(e("b",wa,"Sensitive data hidden",NOW),NOW);check(i.get("b").redacted);check(i.get("b").body.isEmpty());check(i.get("b").title.equals("WhatsApp"));
        i.put(e("c",wa,"Expired",NOW-8*24L*60*60*1000),NOW);check(i.get("c")==null);
        i.put(e("d","com.bank","private",NOW),NOW);check(i.get("d")==null);
        i.retain(Collections.emptySet());check(list(i).isEmpty());
        for(int n=0;n<250;n++)i.put(e("k"+n,vb,"text",NOW),NOW);
        check(list(i).size()==HubIndex.LIMIT);i.clear();check(list(i).isEmpty());
        System.out.println(total+" HubIndex checks passed");
    }
}
