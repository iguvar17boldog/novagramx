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
    public static final Comparator<Post> ORDER = Comparator
            .comparingInt((Post p) -> p.date).reversed()
            .thenComparing(Comparator.comparingLong((Post p) -> p.channelId).reversed())
            .thenComparing(Comparator.comparingInt((Post p) -> p.id).reversed());
    /** Only message identity and timestamp are saved, never message content. */
    public static final class Bookmark {
        public final long channelId;
        public final int id, date;
        public Bookmark(long channelId, int id, int date) {
            if (channelId <= 0 || id <= 0 || date <= 0) throw new IllegalArgumentException("Invalid bookmark");
            this.channelId = channelId; this.id = id; this.date = date;
        }
        public String key() { return channelId + ":" + id; }
        public String encode() { return key() + ":" + date; }
        public static Bookmark parse(String value) {
            try {
                String[] parts = value.split(":", -1);
                if (parts.length != 3) return null;
                return new Bookmark(Long.parseLong(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            } catch (RuntimeException invalid) { return null; }
        }
    }
    public static boolean inTopic(int topic, Set<Long> members, long channelId) {
        return topic == 0 || members.contains(channelId);
    }
    /** User-defined literal phrases, not ML or an automatic judgement of news content. */
    public static Set<String> keywords(String value) {
        Set<String> result = new LinkedHashSet<>();
        if (value == null) return result;
        for (String part : value.split("[,;\\n]")) {
            String term = part.trim().toLowerCase(Locale.ROOT);
            if (!term.isEmpty() && term.length() <= 120 && result.size() < 100) result.add(term);
        }
        return result;
    }
    public static boolean keywordMatch(Post p, Set<String> terms) {
        if (p.protectedContent) return false;
        String text = p.text.toLowerCase(Locale.ROOT);
        for (String term : terms) if (!term.isEmpty() && text.contains(term)) return true;
        return false;
    }
    // Conservative explicit advertising labels, not generic words such as "купити".
    private static final java.util.regex.Pattern AD_TAG = java.util.regex.Pattern.compile(
            "(?<![\\p{L}\\p{N}_])#(?:реклама|ad|advertisement|sponsored|werbung)(?![\\p{L}\\p{N}_])",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    private static final java.util.regex.Pattern AD_LABEL = java.util.regex.Pattern.compile(
            "(?m)^[\\t\\p{Zs}]*(?:реклама|на правах реклами|рекламна інтеграція|advertisement|sponsored|paid promotion|werbung)[\\t\\p{Zs}]*(?:[:：—–-]|$)",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    public static boolean isAdvertisement(Post p) {
        return !p.protectedContent && (AD_TAG.matcher(p.text).find() || AD_LABEL.matcher(p.text).find());
    }
    /** Near-identical copies only: no semantic guesses, preserve numbers and wording. */
    public static String normalizedDuplicateText(Post p) {
        if (p.protectedContent || p.text.length() < 120 || p.text.endsWith("…")) return "";
        return java.text.Normalizer.normalize(p.text, java.text.Normalizer.Form.NFC)
                .replaceAll("[\\s\\p{Zs}]+", " ").trim().toLowerCase(Locale.ROOT);
    }
    /** Input order determines representative (priority sorting, if enabled, happens first). */
    public static List<Post> deduplicate(Collection<Post> source, Set<String> preserved) {
        Map<String,List<Post>> seen = new HashMap<>();
        List<Post> result = new ArrayList<>();
        for (Post p : source) {
            String key = normalizedDuplicateText(p);
            if (key.isEmpty() || preserved.contains(p.key())) { result.add(p); continue; }
            List<Post> group = seen.computeIfAbsent(key, k -> new ArrayList<>());
            boolean duplicate = false;
            for (Post previous : group) {
                if (previous.channelId != p.channelId && Math.abs((long)previous.date-p.date) <= 86400L) {
                    duplicate = true; break;
                }
            }
            if (!duplicate) { group.add(p); result.add(p); }
        }
        return result;
    }
    public static final int ARCHIVE_LIMIT=100, ARCHIVE_TEXT_LIMIT=1200;
    public static final long ARCHIVE_TTL=30L*86400L;
    public static boolean inPeriod(Post p,long now,long seconds) {
        return p.date<=now && (seconds<=0 || p.date>=now-seconds);
    }
    /** Reject stale account slots, including logout/relogin with a different user ID. */
    public static boolean sameOwner(int storedAccount,long storedUid,int account,long uid,boolean activated) {
        return activated && storedAccount>=0 && storedUid>0 && storedAccount==account && storedUid==uid;
    }
    public static boolean validHaeKey(String value) {
        // HAE generates 32 random bytes as a 64-character hexadecimal bearer token.
        return value!=null && value.matches("[0-9a-fA-F]{64}");
    }
    public static boolean archiveEligible(Post p) {
        return !p.protectedContent && !p.text.trim().isEmpty() && p.text.length()<=ARCHIVE_TEXT_LIMIT+1
                && !p.text.equals("Медіапублікація — відкрити оригінал");
    }
    public static final class Archived {
        public final Post post;
        public final long savedAt;
        public Archived(Post post,long savedAt) {
            if(!archiveEligible(post)||savedAt<=0)throw new IllegalArgumentException("Invalid archive");
            this.post=post;this.savedAt=savedAt;
        }
        public boolean validAt(long now) {return savedAt<=now && now-savedAt<=ARCHIVE_TTL;}
    }
    public Post get(String key) {return posts.get(key);}
    public static String excerpt(String value, int limit) {
        if (value == null || limit <= 0) return "";
        String compact = value.replaceAll("[\\s\\p{Zs}]+", " ").trim();
        if (compact.length() <= limit) return compact;
        int end=limit;
        if(Character.isHighSurrogate(compact.charAt(end-1))) end--;
        return compact.substring(0,end)+"…";
    }
    public static Comparator<Post> priorityOrder(Set<Long> priority) {
        return Comparator.comparingInt((Post p) -> priority.contains(p.channelId) ? 0 : 1).thenComparing(ORDER);
    }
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
        // A partial native read can briefly leave the cached unread count at zero.
        // An explicit watermark always wins; infer a fully read top only if neither exists.
        return max == 0 && unreadCount == 0 ? Math.max(0, topMessage) : max;
    }
    public static boolean isSufficientlyVisible(int pixels, int rowHeight, int viewportHeight) {
        int possible = Math.min(rowHeight, viewportHeight);
        return possible > 0 && pixels > 0 && (long)pixels * 100 >= (long)possible * 70;
    }
    /** At most one cumulative read watermark per channel, never for a protected post. */
    public static Map<Long,Post> readTargets(Collection<Post> posts, Set<String> visible) {
        Map<Long,Post> result = new LinkedHashMap<>();
        for (Post p : posts) if (!p.protectedContent && visible.contains(p.key())) {
            Post previous = result.get(p.channelId);
            if (previous == null || p.id > previous.id) result.put(p.channelId, p);
        }
        return result;
    }
    /** Native countDiff=0 clears the entire dialog. Only use that at the known top. */
    public static int readCountDiff(Collection<Post> posts, long channelId, int oldMax, int target, int top) {
        if (top > 0 && target >= top) return 0;
        int count = 0;
        for (Post p : posts) if (p.channelId == channelId && p.id > oldMax && p.id <= target) count++;
        return Math.max(1, count);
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
