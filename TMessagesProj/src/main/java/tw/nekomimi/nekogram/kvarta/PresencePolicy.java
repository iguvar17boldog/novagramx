package tw.nekomimi.nekogram.kvarta;
/** Use only observable Telegram presence, never infer precise times from coarse statuses. */
public final class PresencePolicy {
    public static final int GREEN=0xff28a745, YELLOW=0xffeaea1e, ORANGE=0xffea841e, RED=0xffea1e1e;
    public static int color(boolean online,int lastSeen,int now) {
        if(online)return GREEN;
        if(lastSeen<=0||now<=0||lastSeen>now)return 0;
        long age=(long)now-lastSeen;
        if(age<900)return YELLOW;
        if(age<1800)return ORANGE;
        if(age<3600)return RED;
        return 0;
    }
    private PresencePolicy(){}
}
