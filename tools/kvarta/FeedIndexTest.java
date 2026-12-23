package tw.nekomimi.nekogram.kvarta;
import java.util.*;
public class FeedIndexTest {
    static void check(boolean condition, String msg) { if (!condition) throw new AssertionError(msg); }
    static FeedIndex.Post p(long channel, int id, int time, String text) {
        return new FeedIndex.Post(channel, id, time, "Channel " + channel, text, false);
    }
    public static void main(String[] args) {
        FeedIndex index = new FeedIndex();
        index.upsert(p(1, 5, 100, "old"));
        index.upsert(p(2, 5, 120, "new"));
        index.upsert(p(1, 5, 100, "edited"));
        check(index.sorted().size() == 2, "message IDs scoped by channel; edit deduped");
        check(index.sorted().get(0).channelId == 2, "descending chronology");
        check(index.sorted().get(1).text.equals("edited"), "edit replaces");
        index.upsert(p(1, 9, 120, "tie"));
        check(index.sorted().get(0).channelId == 2, "deterministic tie break");
        FeedIndex.Post protectedPost = new FeedIndex.Post(3, 1, 123, "Protected", "do not retain", true);
        check(protectedPost.text.isEmpty(), "protected content never retained");
        check(!FeedIndex.matches(protectedPost, "retain"), "protected contents not searchable");
        check(FeedIndex.matches(protectedPost, "protected"), "channel title searchable");
        check(FeedIndex.matches(p(1, 1, 1, "Економіка"), "економ"), "Unicode search");
        index.replaceChannel(1, Arrays.asList(p(1, 10, 140, "fresh")));
        check(index.sorted().size() == 2 && index.sorted().get(0).id == 10, "channel history replaces older cached items");
        try { index.replaceChannel(1, Arrays.asList(p(2,1,2,"wrong"))); throw new AssertionError("cross-channel row accepted"); }
        catch (IllegalArgumentException expected) {}
        check(index.sorted().size() == 2, "failed replacement is atomic");
        index.mergeChannel(1, Arrays.asList(p(1, 1, 50, "older"),p(1, 10, 140,"edit")));
        check(index.contains("1:1") && index.sorted().size() == 3, "older page merged without duplicates");
        index.refreshChannel(1, Arrays.asList(p(1, 11, 150, "latest")), 10);
        check(index.contains("1:1") && !index.contains("1:10") && index.contains("1:11"), "latest window replaces deleted rows and keeps older page");
        try { index.mergeChannel(1, Arrays.asList(p(2, 10, 140,"wrong"))); throw new AssertionError("wrong channel"); }
        catch (IllegalArgumentException expected) {}
        check(index.sorted().size() == 3, "invalid older page atomic");
        index.retainChannels(Collections.singleton(2L));
        check(index.sorted().size() == 1 && index.sorted().get(0).channelId == 2, "unsubscribe removal");
        for (int i=1; i<=FeedIndex.MAX_POSTS+5; i++) index.upsert(p(2,i,i,"cap"));
        check(index.sorted().size() == FeedIndex.MAX_POSTS, "memory bound");
        check(index.sorted().get(0).id == FeedIndex.MAX_POSTS+5, "newest retained");
        index.clear(); check(index.sorted().isEmpty(), "clear on close");
        System.out.println("KVARTA FeedIndex: R0.3 assertions passed");
    }
}
