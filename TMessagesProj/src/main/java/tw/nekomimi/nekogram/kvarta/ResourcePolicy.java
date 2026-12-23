package tw.nekomimi.nekogram.kvarta;
/** Resource budgets only; no background service and no measured power claim. */
public final class ResourcePolicy {
    public static final int NORMAL=0,BALANCED=1,ECO=2,MANUAL=3;
    public static int effective(int requested,boolean adaptive,boolean powerSave,boolean metered){
        int p=Math.max(NORMAL,Math.min(MANUAL,requested));
        if(!adaptive||p==MANUAL)return p;
        if(powerSave)return Math.max(p,ECO);
        if(metered)return Math.max(p,BALANCED);
        return p;
    }
    public static boolean autoRefresh(int p){return p!=MANUAL;}
    public static long interval(int p){return p==NORMAL?180000L:p==BALANCED?300000L:600000L;}
    public static long step(int p){return p==NORMAL?850L:p==BALANCED?1200L:1800L;}
    public static int batch(int p){return p==NORMAL?25:p==BALANCED?18:10;}
    public static boolean reduceMedia(int p){return p>=ECO;}
    private ResourcePolicy(){}
}
