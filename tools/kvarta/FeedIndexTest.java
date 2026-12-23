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
        check(FeedIndex.readMax(10, 20, 3, 30) == 20, "live read watermark supersedes stale dialog");
        check(FeedIndex.readMax(10, 12, 0, 30) == 12, "explicit watermark not overridden by stale zero unread count");
        check(FeedIndex.readMax(0, 0, 0, 30) == 30, "fully read unknown watermark fallback");
        check(!FeedIndex.isSufficientlyVisible(69,100,500) && FeedIndex.isSufficientlyVisible(70,100,500), "70 percent visibility threshold");
        check(FeedIndex.isSufficientlyVisible(350,1000,500), "long post visibility relative to viewport");
        List<FeedIndex.Post> visiblePosts = Arrays.asList(p(1,5,10,"old"), p(1,8,20,"new"), p(2,3,10,"other"),
                new FeedIndex.Post(3,1,10,"protected","hidden",true));
        Map<Long,FeedIndex.Post> reads = FeedIndex.readTargets(visiblePosts, new HashSet<>(Arrays.asList("1:5","1:8","2:3","3:1")));
        check(reads.size()==2 && reads.get(1L).id==8 && reads.get(2L).id==3, "one highest visible watermark per channel; protected skipped");
        check(FeedIndex.readTargets(visiblePosts, Collections.singleton("1:5")).get(1L).id==5, "nonvisible newer post not read");
        check(FeedIndex.readCountDiff(visiblePosts,1,4,8,10)==2, "partial read counts channel-specific known messages");
        check(FeedIndex.readCountDiff(visiblePosts,1,8,9,10)==1, "partial read never sends countDiff zero");
        check(FeedIndex.readCountDiff(visiblePosts,1,4,8,8)==0, "known top clears dialog");
        check(FeedIndex.readMax(10, 12, 3, 30) == 12, "unread top is not hidden");
        List<Long> queue = new ArrayList<>();
        for (long i=1; i<=75; i++) queue.add(i);
        FeedIndex.prioritize(queue, true, new HashSet<>(Arrays.asList(70L,71L)));
        check(queue.get(0)==1L && queue.get(1)==70L && queue.get(2)==71L, "in-flight head preserved; folder prioritized");
        check(new HashSet<>(queue).size()==75, "no pending channels lost on reorder");
        check(FeedIndex.refreshCursor(20, 50, 60, true)==60, "gap reopens older cursor");
        check(FeedIndex.refreshCursor(20, 50, 45, true)==20, "overlapping refresh preserves cursor");
        check(FeedIndex.refreshCursor(20, 50, 45, false)==0, "short page exhausted");
        FeedIndex.Bookmark mark = new FeedIndex.Bookmark(9999999999L,42,1700000000);
        FeedIndex.Bookmark parsed = FeedIndex.Bookmark.parse(mark.encode());
        check(parsed != null && parsed.key().equals(mark.key()) && parsed.date == mark.date, "bookmark roundtrip; 64-bit channel ID");
        check(FeedIndex.Bookmark.parse("1:2:0") == null && FeedIndex.Bookmark.parse("1:2:3:4") == null
                && FeedIndex.Bookmark.parse("invalid") == null && FeedIndex.Bookmark.parse(null) == null, "malformed bookmarks rejected");
        check(!mark.encode().contains("Channel"), "only numeric identity persisted");
        check(FeedIndex.inTopic(0, Collections.emptySet(), 5L), "all topics unfiltered");
        check(!FeedIndex.inTopic(1, Collections.emptySet(), 5L), "empty topic does not leak other channels");
        check(FeedIndex.inTopic(1, Collections.singleton(5L), 5L) && !FeedIndex.inTopic(1, Collections.singleton(5L), 6L), "explicit membership");
        Set<String> terms = FeedIndex.keywords(" НБУ, інфляція; NVIDIA\nНБУ, , ");
        check(terms.size()==3 && terms.contains("нбу"), "literal keywords normalized and deduplicated");
        check(FeedIndex.keywordMatch(p(1,1,1,"Рішення НБУ"),terms), "Ukrainian case-insensitive match");
        check(!FeedIndex.keywordMatch(protectedPost,terms), "protected excluded from monitoring");
        check(!FeedIndex.keywordMatch(p(1,1,1,"unrelated"),terms), "unrelated content not matched");
        check(FeedIndex.keywords(null).isEmpty() && FeedIndex.keywords(" , ; ").isEmpty(), "empty input safe");
        List<FeedIndex.Post> prioritized = new ArrayList<>(Arrays.asList(p(1,1,30,"a"),p(2,1,20,"b"),p(2,2,25,"c")));
        prioritized.sort(FeedIndex.priorityOrder(Collections.singleton(2L)));
        check(prioritized.get(0).id==2 && prioritized.get(0).channelId==2 && prioritized.get(2).channelId==1, "priority group chronological");
        check(FeedIndex.isAdvertisement(p(1,1,1,"Купуйте новинку #РЕКЛАМА")), "explicit Ukrainian ad hashtag");
        check(FeedIndex.isAdvertisement(p(1,1,1,"Реклама: новий продукт")), "explicit advertising header");
        check(FeedIndex.isAdvertisement(p(1,1,1,"News\nНа правах реклами")), "explicit advertising footer");
        check(FeedIndex.isAdvertisement(p(1,1,1,"Paid promotion — offer")), "English advertising label");
        check(!FeedIndex.isAdvertisement(p(1,1,1,"Реклама в економіці: аналіз ринку")), "ordinary news discussion stays");
        check(!FeedIndex.isAdvertisement(p(1,1,1,"#advertisingindustry #admin")), "longer words not matched");
        check(!FeedIndex.isAdvertisement(new FeedIndex.Post(1,1,1,"Protected","#реклама",true)), "protected ads not analyzed");
        String longText = "Детальний огляд економічних показників і динаміки промисловості. "
                + "Інфляція 10 відсотків, показники зайнятості 7 відсотків. За даними статистики.";
        List<FeedIndex.Post> copies=Arrays.asList(p(1,1,100,longText),p(2,2,110,longText.toUpperCase(Locale.ROOT)),
                p(3,3,120,longText.replace("10","11")),p(4,4,100000,longText));
        List<FeedIndex.Post> clean=FeedIndex.deduplicate(copies,Collections.emptySet());
        check(clean.size()==3 && clean.get(1).channelId==3 && clean.get(2).channelId==4,"exact cross-channel duplicates only; numbers and old reports kept");
        check(FeedIndex.deduplicate(copies,Collections.singleton("2:2")).size()==4,"saved duplicates not hidden");
        check(FeedIndex.deduplicate(Arrays.asList(p(1,1,10,"Тривога"),p(2,1,11,"Тривога")),Collections.emptySet()).size()==2,"short alerts never hidden");
        check(FeedIndex.deduplicate(Arrays.asList(p(1,1,100,longText),p(1,2,110,longText)),Collections.emptySet()).size()==2,"same-channel repeated update kept");
        check(FeedIndex.normalizedDuplicateText(new FeedIndex.Post(1,1,1,"Protected",longText,true)).isEmpty(),"protected excluded from dedup");
        check(FeedIndex.excerpt("abcdef",3).equals("abc…"),"excerpt bounded");
        long now=2000000L;
        check(FeedIndex.inPeriod(p(1,1,(int)(now-86400),"a"),now,86400),"24 hour boundary included");
        check(!FeedIndex.inPeriod(p(1,1,(int)(now-86401),"a"),now,86400),"outside 24 hour window");
        check(!FeedIndex.inPeriod(p(1,1,(int)(now+1),"a"),now,0),"future messages excluded");
        FeedIndex.Archived archived=new FeedIndex.Archived(p(1,1,10,"preview"),now);
        check(archived.validAt(now+FeedIndex.ARCHIVE_TTL),"expiry boundary");
        check(!archived.validAt(now+FeedIndex.ARCHIVE_TTL+1)&&!archived.validAt(now-1),"expired and future archive excluded");
        try {new FeedIndex.Archived(protectedPost,now);throw new AssertionError("protected archive allowed");}
        catch(IllegalArgumentException expected){}
        check(!FeedIndex.archiveEligible(p(1,1,1,"Медіапублікація — відкрити оригінал")),"placeholder not archived");
        check(FeedIndex.sameOwner(0,999L,0,999L,true),"same active account slot and ID");
        check(!FeedIndex.sameOwner(0,999L,0,1000L,true),"reused account slot rejected");
        check(!FeedIndex.sameOwner(0,999L,1,999L,true),"different account slot rejected");
        check(!FeedIndex.sameOwner(0,999L,0,999L,false),"logged out rejected");
        check(!FeedIndex.sameOwner(-1,0L,-1,0L,true),"uninitialized identity rejected");
        String synthetic = new String(new char[64]).replace('\0','a');
        check(FeedIndex.validHaeKey(synthetic),"64 hex synthetic key accepted");
        check(!FeedIndex.validHaeKey(synthetic+"0")&&!FeedIndex.validHaeKey(synthetic.substring(1)),"wrong length rejected");
        check(!FeedIndex.validHaeKey(synthetic.substring(1)+"g")&&!FeedIndex.validHaeKey(null),"nonhex and null rejected");
        check(!FeedIndex.validHaeKey(synthetic+"\r\n"),"header injection rejected");
        System.out.println("KVARTA FeedIndex: R1.0 RC2 assertions passed");
    }
}
