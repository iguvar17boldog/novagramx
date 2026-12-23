package tw.nekomimi.nekogram.kvarta;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative, explainable on-device topic hints, not verified evidence or embeddings. */
public final class IntelligenceIndex {
    private static final Map<String,String[]> TERMS=new LinkedHashMap<>();
    static{
        TERMS.put("capital_finance",new String[]{"capital","investment","bond","debt","credit","liquidity","interest rate","капітал","інвестиц","облігац","борг","кредит","ліквід","відсотков","kapital","investition","anleihe","liquidität","zins"});
        TERMS.put("ai_technology",new String[]{"artificial intelligence","ai","llm","gpu","semiconductor","data center","data centre","compute","штучний інтелект","ші","напівпровід","дата-центр","чип","rechenzentrum","halbleiter","künstliche intelligenz","ki"});
        TERMS.put("energy_industry",new String[]{"energy","electricity","electric grid","oil","gas","factory","industrial","power plant","енерг","електроенерг","нафта","завод","промислов","kraftwerk","energie","industrie","strom"});
        TERMS.put("macro_fiscal",new String[]{"inflation","gdp","budget","tax","deficit","trade balance","інфляц","ввп","бюджет","подат","дефіцит","торговельний баланс","inflation","steuer","haushalt","bip","defizit"});
        TERMS.put("labour_demography",new String[]{"employment","wages","migration","labour","labor","unemployment","worker","зайнят","зарплат","міграц","безробіт","робоча сила","arbeitslos","beschäftigung","lohn","migration"});
        TERMS.put("institutions_geopolitics",new String[]{"sanction","procurement","institution","election","tariff","corruption","regulation","санкц","закупівл","вибор","мит","корупц","регул","sanktion","wahl","zoll","korruption","regulierung"});
    }
    public static Map<String,List<String>> classify(FeedIndex.Post p){
        Map<String,List<String>> found=new LinkedHashMap<>();
        if(p==null||p.protectedContent||p.text.trim().isEmpty())return found;
        String text=norm(p.text);
        for(var e:TERMS.entrySet()){
            List<String> matched=new ArrayList<>();
            for(String term:e.getValue())if(has(text,term)&&!matched.contains(term))matched.add(term);
            if(!matched.isEmpty())found.put(e.getKey(),matched);
        }
        return found;
    }
    private static String norm(String s){return s==null?"":s.toLowerCase(Locale.ROOT).replace('’','\'').trim();}
    private static boolean has(String text,String term){
        // Short tokens must be whole words ("ai" must not match "chair").
        if(term.length()<=3)return Pattern.compile("(?<![\\p{L}\\p{N}])"+Pattern.quote(term)+"(?![\\p{L}\\p{N}])").matcher(text).find();
        return text.contains(term);
    }
    public static int score(FeedIndex.Post p,String query){
        String q=norm(query);
        if(p==null||p.protectedContent||q.isEmpty())return 0;
        String text=norm(p.text);int score=0;
        if(has(text,q))score+=10;
        for(String token:q.split("[\\s,;]+"))if(token.length()>2&&has(text,token))score+=2;
        Map<String,List<String>> found=classify(p);
        for(var e:TERMS.entrySet()){
            boolean requested=e.getKey().equals(q);
            for(String term:e.getValue())if(has(q,term)){requested=true;break;}
            if(requested&&found.containsKey(e.getKey()))score+=Math.min(4,found.get(e.getKey()).size());
        }
        return score;
    }
    private IntelligenceIndex(){}
}
