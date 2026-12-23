package tw.nekomimi.nekogram.kvarta;

import java.util.*;

/** Account-local, ephemeral preview index. No persistence or external transfers. */
public final class FeedIndex {
    public static final int MAX_POSTS = 1500;
    public static final class Post {
        public final long channelId;
        public final int id, date;
        public final String channel, text;
        public final boolean protectedContent;
        public Post(long channelId, int id, int date, String channel, String text, boolean protectedContent) {
            if (channelId <= 0 || id <= 0 || date <= 0) throw new IllegalArgumentException("Invalid post identity");
            this.channelId = channelId; this.id = id; this.date = date;
            this.channel = channel == null ? "" : channel;
            this.protectedContent = protectedContent;
            this.text = protectedContent ? "" : (text == null ? "" : text);
        }
        public String key() { return channelId + ":" + id; }
    }
    private static final Comparator<Post> ORDER = Comparator
            .comparingInt((Post p) -> p.date).reversed()
            .thenComparing(Comparator.comparingLong((Post p) -> p.channelId).reversed())
            .thenComparing(Comparator.comparingInt((Post p) -> p.id).reversed());
    private final Map<String, Post> posts = new HashMap<>();
    public boolean contains(String key) { return posts.containsKey(key); }
    public void clear() { posts.clear(); }
    public void upsert(Post post) { posts.put(post.key(), post); trim(); }
    public void replaceChannel(long channel, Collection<Post> fresh) {
        List<Post> checked = new ArrayList<>(fresh);
        for (Post p : checked) if (p.channelId != channel) throw new IllegalArgumentException("Account/channel mismatch");
        posts.values().removeIf(p -> p.channelId == channel);
        for (Post p : checked) posts.put(p.key(), p);
        trim();
    }
    public void mergeChannel(long channel, Collection<Post> fresh) {
        List<Post> checked = new ArrayList<>(fresh);
        for (Post p : checked) if (p.channelId != channel) throw new IllegalArgumentException("Account/channel mismatch");
        for (Post p : checked) posts.put(p.key(), p);
        trim();
    }
    public void refreshChannel(long channel, Collection<Post> fresh, int oldestId) {
        List<Post> checked = new ArrayList<>(fresh);
        for (Post p : checked) if (p.channelId != channel) throw new IllegalArgumentException("Account/channel mismatch");
        posts.values().removeIf(p -> p.channelId == channel && (oldestId == Integer.MAX_VALUE || p.id >= oldestId));
        mergeChannel(channel, checked);
    }
    public void retainChannels(Set<Long> channels) { posts.values().removeIf(p -> !channels.contains(p.channelId)); }
    private void trim() {
        if (posts.size() <= MAX_POSTS) return;
        List<Post> sorted = sorted();
        for (int i = MAX_POSTS; i < sorted.size(); i++) posts.remove(sorted.get(i).key());
    }
    public List<Post> sorted() {
        List<Post> r = new ArrayList<>(posts.values());
        r.sort(ORDER);
        return r;
    }
    /** Native read watermark plus the last known fully read dialog top. */
    public static int readMax(int dialogMax, int liveMax, int unreadCount, int topMessage) {
        int max = Math.max(dialogMax, liveMax);
        return unreadCount == 0 ? Math.max(max, topMessage) : max;
    }
    /** Keep the in-flight head; prioritize the selected folder for remaining requests. */
    public static void prioritize(List<Long> pending, boolean inFlight, Set<Long> preferred) {
        if (pending.size() < 2) return;
        pending.subList(inFlight ? 1 : 0, pending.size()).sort(
                Comparator.comparingInt(id -> preferred.contains(id) ? 0 : 1));
    }
    public static int refreshCursor(Integer previousCursor, int previousNewest, int pageOldest, boolean fullPage) {
        if (!fullPage || pageOldest == Integer.MAX_VALUE) return 0;
        if (previousCursor == null || (previousNewest > 0 && pageOldest > previousNewest)) return pageOldest;
        return previousCursor;
    }
    public static boolean matches(Post p, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return q.isEmpty() || p.channel.toLowerCase(Locale.ROOT).contains(q)
                || (!p.protectedContent && p.text.toLowerCase(Locale.ROOT).contains(q));
    }
}
