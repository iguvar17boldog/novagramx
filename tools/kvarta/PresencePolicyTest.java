package tw.nekomimi.nekogram.kvarta;
public final class PresencePolicyTest {
    private static int checks;
    private static void expect(int actual,int expected){
        checks++;if(actual!=expected)throw new AssertionError("presence check "+checks);
    }
    public static void main(String[] args){
        int now=100000;
        expect(PresencePolicy.color(true,0,now),PresencePolicy.GREEN);
        expect(PresencePolicy.color(false,now,now),PresencePolicy.YELLOW);
        expect(PresencePolicy.color(false,now-899,now),PresencePolicy.YELLOW);
        expect(PresencePolicy.color(false,now-900,now),PresencePolicy.ORANGE);
        expect(PresencePolicy.color(false,now-1799,now),PresencePolicy.ORANGE);
        expect(PresencePolicy.color(false,now-1800,now),PresencePolicy.RED);
        expect(PresencePolicy.color(false,now-3599,now),PresencePolicy.RED);
        expect(PresencePolicy.color(false,now-3600,now),0);
        expect(PresencePolicy.color(false,-100,now),0);
        expect(PresencePolicy.color(false,0,now),0);
        expect(PresencePolicy.color(false,now+1,now),0);
        System.out.println("PresencePolicy: "+checks+" passed");
    }
}
