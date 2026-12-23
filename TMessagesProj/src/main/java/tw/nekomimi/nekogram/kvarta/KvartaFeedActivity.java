package tw.nekomimi.nekogram.kvarta;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import java.text.SimpleDateFormat;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import java.util.*;
import tw.nekomimi.nekogram.NekoConfig;

/** User-opened channel previews, not Telegram Premium News or an AI ingestion system. */
public final class KvartaFeedActivity extends BaseFragment {
    private static final int BATCH = 25, PER_CHANNEL = 10, PAGE_CAP = 6;
    private static final long STEP_MS = 850, TIMEOUT_MS = 25000, READ_DWELL_MS = 2500;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FeedIndex index = new FeedIndex();
    private static final long AUTO_MS = 180000, BATCH_PAUSE_MS = 5000, NETWORK_RETRY_MS = 60000;
    private final Map<Long,Integer> olderOffsets = new HashMap<>(), newestSeen = new HashMap<>();
    private final Map<String,MediaPreview> media = new HashMap<>();
    private boolean older, resumed, initialized, scanningDialogs;
    private int totalQueued;
    private final Map<Long,Integer> timeouts = new HashMap<>();
    private final Runnable continueQueue = this::continuePending;
    private final Map<Long,Integer> readSnapshot = new HashMap<>();
    // One read pass per user scroll, never cascade through rows removed by the unread filter.
    private boolean scrollGesture, initialReadArmed;
    private int scrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
    private final Set<String> readCandidates = new LinkedHashSet<>();
    private final Runnable captureInitialRead = this::captureReadCandidates;
    private final Runnable finishReadDwell = this::confirmVisibleReads;
    private final Runnable checkReadState = new Runnable() {
        @Override public void run() {
            if (!resumed || destroyed) return;
            boolean changed = false;
            for (long id : channels) {
                int max = readMax(id);
                if (!Objects.equals(readSnapshot.put(id, max), max)) changed = true;
            }
            if (changed) render();
            handler.postDelayed(this, 2000);
        }
    };
    private long lastRefresh;
    private final Runnable autoRefresh = new Runnable() {
        @Override public void run() {
            if (!resumed || destroyed) return;
            if (!active && !pending.isEmpty()) scheduleContinuation(0);
            else if (!active && SystemClock.elapsedRealtime() >= cooldownUntil
                    && SystemClock.elapsedRealtime() - lastRefresh >= AUTO_MS) startRefresh();
            handler.postDelayed(this, AUTO_MS);
        }
    };
    private static final class MediaPreview {
        final ImageLocation location;
        final Object parent;
        final boolean video;
        MediaPreview(ImageLocation location, Object parent, boolean video) {
            this.location = location; this.parent = parent; this.video = video;
        }
    }
    private final List<Long> pending = new ArrayList<>();
    private final Set<Long> channels = new LinkedHashSet<>();
    private final List<MessagesController.DialogFilter> filters = new ArrayList<>();
    private final List<FeedIndex.Post> displayed = new ArrayList<>();
    private ListView list;
    private SwipeRefreshLayout swipe;
    private FeedAdapter adapter;
    private TextView status;
    private EditText search;
    private Spinner folder;
    private CheckBox unread;
    private Button refresh, more;
    private boolean active, destroyed, partial;
    private int generation, activeRequest, scanned, failures, batchRemaining, folderPage, protectedSkipped;
    private long cooldownUntil;
    private String notice = "";
    private int dp(int n) { return AndroidUtilities.dp(n); }
    private boolean valid(int token) { return !destroyed && active && token == generation && getUserConfig().isClientActivated(); }

    @Override public View createView(Context context) {
        actionBar.setTitle("KVARTA Feed R0.5");
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(12), dp(6), dp(12), dp(4));
        root.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        folder = new Spinner(context);
        folder.setBackgroundTintList(ColorStateList.valueOf(accent()));
        folder.setContentDescription("Папка каналів");
        controls.addView(folder, new LinearLayout.LayoutParams(-1, -2));
        search = new EditText(context);
        search.setSingleLine(true);
        search.setHint("Пошук за каналом або текстом");
        search.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        search.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        search.setBackgroundTintList(ColorStateList.valueOf(accent()));
        search.setTextSize(15);
        controls.addView(search, new LinearLayout.LayoutParams(-1, -2));
        unread = new CheckBox(context);
        unread.setText("Лише непрочитані");
        unread.setChecked(true);
        unread.setTextColor(foreground());
        unread.setButtonTintList(ColorStateList.valueOf(accent()));
        unread.setTextSize(14);
        controls.addView(unread);
        LinearLayout buttons = new LinearLayout(context);
        refresh = new Button(context); refresh.setText("Оновити");
        more = new Button(context); more.setText("Старіші");
        styleButton(refresh); styleButton(more);
        refresh.setAllCaps(false); more.setAllCaps(false);
        buttons.addView(refresh, new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        moreParams.leftMargin = dp(8);
        buttons.addView(more, moreParams);
        controls.addView(buttons);
        status = new TextView(context); status.setTextSize(12);
        status.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        controls.addView(status, new LinearLayout.LayoutParams(-1, -2));
        list = new ListView(context);
        list.setDivider(new ColorDrawable(Theme.getColor(Theme.key_divider)));
        list.setDividerHeight(dp(1));
        adapter = new FeedAdapter(context);
        list.setAdapter(adapter);
        swipe = new SwipeRefreshLayout(context);
        swipe.setColorSchemeColors(accent());
        swipe.setProgressBackgroundColorSchemeColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        swipe.addView(list, new ViewGroup.LayoutParams(-1, -1));
        swipe.setOnChildScrollUpCallback((layout, child) -> list.canScrollVertically(-1));
        swipe.setOnRefreshListener(this::requestRefresh);
        root.addView(swipe, new LinearLayout.LayoutParams(-1, 0, 1f));
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                scrollState = state;
                if (state == SCROLL_STATE_TOUCH_SCROLL) {
                    scrollGesture = true;
                    handler.removeCallbacks(captureInitialRead);
                    initialReadArmed = true;
                }
                if (state != SCROLL_STATE_IDLE) cancelVisibleReads();
                else if (scrollGesture) {
                    scrollGesture = false;
                    captureReadCandidates();
                }
            }
            @Override public void onScroll(AbsListView view, int first, int count, int total) {}
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < displayed.size()) openOriginal(displayed.get(position));
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { render(); }
            public void afterTextChanged(Editable s) {}
        });
        unread.setOnCheckedChangeListener((v, checked) -> render());
        folder.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { prioritizePending(); render(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        refresh.setOnClickListener(v -> requestRefresh());
        more.setOnClickListener(v -> { if (!pending.isEmpty()) startBatch(); else startOlder(); });
        fragmentView = root;
        populateFilters(context);
        seedKnownChannels();
        notice = "Попередній перегляд кешу";
        render();
        return fragmentView;
    }
    private int foreground() { return Theme.getColor(Theme.key_windowBackgroundWhiteBlackText); }
    private int accent() { return Theme.getColor(Theme.key_windowBackgroundWhiteBlueText); }
    private int muted() { return Theme.getColor(Theme.key_windowBackgroundWhiteGrayText); }
    private GradientDrawable rounded(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(8)); return d;
    }
    private void styleButton(Button b) {
        b.setTextColor(foreground()); b.setTextSize(14);
        int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
        int tint = foreground();
        int blended = Color.rgb((Color.red(bg)*9+Color.red(tint))/10,
                (Color.green(bg)*9+Color.green(tint))/10, (Color.blue(bg)*9+Color.blue(tint))/10);
        b.setBackground(rounded(blended));
    }
    private void populateFilters(Context ctx) {
        filters.clear();
        List<String> names = new ArrayList<>();
        names.add("Усі підписані канали");
        for (MessagesController.DialogFilter f : getMessagesController().getDialogFilters()) {
            if (f.id == 0 || f.locked || f.name == null || f.name.trim().isEmpty()) continue;
            filters.add(f); names.add(f.name);
        }
        ArrayAdapter<String> a = new ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, names) {
            @Override public View getView(int position, View convert, ViewGroup parent) {
                TextView t = (TextView) super.getView(position, convert, parent);
                t.setTextColor(foreground()); t.setTextSize(15); t.setPadding(dp(4),dp(8),dp(4),dp(8));
                return t;
            }
            @Override public View getDropDownView(int position, View convert, ViewGroup parent) {
                TextView t = (TextView) super.getDropDownView(position, convert, parent);
                t.setTextColor(foreground());
                t.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite)); return t;
            }
        };
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        folder.setPopupBackgroundDrawable(new ColorDrawable(Theme.getColor(Theme.key_windowBackgroundWhite)));
        folder.setAdapter(a);
    }
    private TLRPC.Chat joinedChannel(long id) {
        TLRPC.Chat c = getMessagesController().getChat(id);
        return c instanceof TLRPC.TL_channel && !c.megagroup && !c.gigagroup
                && ChatObject.isInChat(c) && !ChatObject.isKickedFromChat(c) ? c : null;
    }
    private FeedIndex.Post post(TLRPC.Chat c, TLRPC.Message message) {
        if (!(message instanceof TLRPC.TL_message) || message.id <= 0 || message.date <= 0
                || message.peer_id == null || message.peer_id.channel_id != c.id) return null;
        boolean restricted = c.noforwards || message.noforwards;
        String content = restricted ? "" : message.message;
        if (!restricted && (content == null || content.trim().isEmpty())) content = "Медіапублікація — відкрити оригінал";
        if (content != null && content.length() > 1200) content = content.substring(0, 1200) + "…";
        FeedIndex.Post p = new FeedIndex.Post(c.id, message.id, message.date, c.title, content, restricted);
        media.remove(p.key());
        if (!restricted && message.media != null && !message.media.spoiler && message.media.ttl_seconds == 0
                && (message.media instanceof TLRPC.TL_messageMediaPhoto || message.media instanceof TLRPC.TL_messageMediaDocument)) {
            MessageObject nativeMessage = new MessageObject(getCurrentAccount(), message, false, false);
            if (nativeMessage.hasMediaSpoilers()) return p;
            TLRPC.Photo photo = MessageObject.getPhoto(message);
            TLRPC.Document document = MessageObject.getDocument(message);
            if (photo != null && photo.sizes != null) {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, 320);
                if (size != null) media.put(p.key(), new MediaPreview(ImageLocation.getForPhoto(size, photo), nativeMessage, false));
            } else if (MessageObject.isVideoMessage(message) && document != null && document.thumbs != null) {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 320);
                if (size != null) media.put(p.key(), new MediaPreview(ImageLocation.getForDocument(size, document), nativeMessage, true));
            }
        }
        return p;
    }
    private void seedKnownChannels() {
        channels.clear();
        List<TLRPC.Dialog> dialogs = new ArrayList<>(getMessagesController().getAllDialogs());
        dialogs.sort((a,b) -> Integer.compare(b.last_message_date, a.last_message_date));
        for (TLRPC.Dialog d : dialogs) {
            if (d.id >= 0 || DialogObject.isEncryptedDialog(d.id)) continue;
            TLRPC.Chat c = joinedChannel(-d.id);
            if (c == null || !channels.add(c.id)) continue;
            // Native cached dialog message only; never read private or secret chat history.
            ArrayList<MessageObject> cached = getMessagesController().dialogMessage.get(d.id);
            if (cached != null) for (MessageObject m : cached) {
                FeedIndex.Post p = m == null || m.messageOwner == null || index.contains(c.id + ":" + m.messageOwner.id) ? null : post(c, m.messageOwner);
                if (p != null && !index.contains(p.key())) index.upsert(p);
            }
        }
        index.retainChannels(channels);
        olderOffsets.keySet().retainAll(channels);
        newestSeen.keySet().retainAll(channels);
        readSnapshot.keySet().retainAll(channels);
    }
    private void requestRefresh() {
        // Finish outstanding channels first rather than restarting at the first 25.
        if (active) { notice = "Оновлення вже виконується…"; render(); return; }
        if (!pending.isEmpty()) startBatch(); else startRefresh();
    }
    private boolean mayMarkRead() {
        return resumed && !destroyed && getUserConfig().isClientActivated()
                && NekoConfig.sendReadMessagePackets.Bool()
                && !getMessagesController().ignoreSetOnline;
    }
    private void cancelVisibleReads() {
        handler.removeCallbacks(finishReadDwell);
        readCandidates.clear();
    }
    private Set<String> visibleReadKeys() {
        Set<String> result = new LinkedHashSet<>();
        if (list == null || !list.isShown() || !list.hasWindowFocus()
                || list.getWindowVisibility() != View.VISIBLE || list.getHeight() <= 0) return result;
        int viewportTop = list.getPaddingTop(), viewportBottom = list.getHeight() - list.getPaddingBottom();
        int viewportHeight = viewportBottom - viewportTop;
        if (viewportHeight <= 0) return result;
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            Object tag = child.getTag();
            int pixels = Math.max(0, Math.min(child.getBottom(), viewportBottom)
                    - Math.max(child.getTop(), viewportTop));
            if (tag instanceof String && FeedIndex.isSufficientlyVisible(pixels, child.getHeight(), viewportHeight)) {
                result.add((String)tag);
            }
        }
        return result;
    }
    private void captureReadCandidates() {
        cancelVisibleReads();
        if (!mayMarkRead() || scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) return;
        readCandidates.addAll(visibleReadKeys());
        if (!readCandidates.isEmpty()) handler.postDelayed(finishReadDwell, READ_DWELL_MS);
    }
    private void confirmVisibleReads() {
        if (!mayMarkRead() || scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
            cancelVisibleReads(); return;
        }
        Set<String> visible = visibleReadKeys();
        visible.retainAll(readCandidates);
        cancelVisibleReads();
        // Only messages still bound to visible rows after dwell qualify.
        Map<Long,FeedIndex.Post> targets = FeedIndex.readTargets(displayed, visible);
        boolean changed = false;
        for (FeedIndex.Post p : targets.values()) changed |= markViewed(p);
        if (changed) render();
    }
    private boolean markViewed(FeedIndex.Post p) {
        if (!mayMarkRead() || p.protectedContent) return false;
        TLRPC.Chat c = joinedChannel(p.channelId);
        TLRPC.Dialog d = getMessagesController().getDialog(-p.channelId);
        if (c == null || c.noforwards || d == null) return false;
        int oldMax = readMax(p.channelId);
        if (p.id <= oldMax) return false;
        int countDiff = FeedIndex.readCountDiff(index.sorted(), p.channelId, oldMax, p.id, d.top_message);
        // Native controller updates local watermark/storage/badges and sends channels.readHistory.
        // Do not send MAX_VALUE or mark the whole dialog read for a partial history.
        getMessagesController().markDialogAsRead(-p.channelId, p.id, p.id, p.date,
                false, 0, countDiff, true, 0);
        return true;
    }
    private int readMax(long channelId) {
        long dialogId = -channelId;
        TLRPC.Dialog d = getMessagesController().getDialog(dialogId);
        Integer live = getMessagesController().dialogs_read_inbox_max.get(dialogId);
        return FeedIndex.readMax(d == null ? 0 : d.read_inbox_max_id, live == null ? 0 : live,
                d == null ? -1 : d.unread_count, d == null ? 0 : d.top_message);
    }
    private boolean inSelectedFolder(long id) {
        int selected = folder.getSelectedItemPosition() - 1;
        if (selected < 0 || selected >= filters.size()) return true;
        TLRPC.Dialog d = getMessagesController().getDialog(-id);
        return d != null && filters.get(selected).includesDialog(getAccountInstance(), -id, d);
    }
    private void prioritizePending() {
        if (folder == null || pending.size() < 2) return;
        // The first queued item belongs to an in-flight history request, if any.
        Set<Long> preferred = new HashSet<>();
        for (long id : pending) if (inSelectedFolder(id)) preferred.add(id);
        FeedIndex.prioritize(pending, activeRequest != 0, preferred);
    }
    private void continuePending() {
        if (resumed && !destroyed && !active && !pending.isEmpty()) startBatch();
    }
    private void scheduleContinuation(long delay) {
        handler.removeCallbacks(continueQueue);
        if (!resumed || destroyed || pending.isEmpty()) return;
        handler.postDelayed(continueQueue, Math.max(delay, Math.max(0L, cooldownUntil - SystemClock.elapsedRealtime())));
    }
    private void startRefresh() {
        if (active || destroyed || !resumed || !getUserConfig().isClientActivated()) return;
        if (SystemClock.elapsedRealtime() < cooldownUntil) { notice = "Пауза після FLOOD_WAIT; повторіть пізніше."; render(); return; }
        handler.removeCallbacks(continueQueue);
        active = true; scanningDialogs = true; generation++; partial = false; scanned = failures = folderPage = protectedSkipped = 0;
        pending.clear(); timeouts.clear(); totalQueued = 0; older = false; lastRefresh = SystemClock.elapsedRealtime();
        seedKnownChannels();
        notice = "Оновлення списку каналів…";
        render();
        scanDialogs(generation, 0);
    }
    private void scanDialogs(int token, int archiveFolder) {
        if (!valid(token)) return;
        MessagesController mc = getMessagesController();
        // Use the existing dialog loader so pagination and cache remain consistent with Telegram.
        if (mc.isServerDialogsEndReached(archiveFolder)) { nextFolder(token, archiveFolder); return; }
        if (folderPage >= PAGE_CAP) { partial = true; nextFolder(token, archiveFolder); return; }
        folderPage++;
        if (!mc.isLoadingDialogs(archiveFolder)) mc.loadDialogs(archiveFolder, 0, 100, false);
        awaitDialogPage(token, archiveFolder, 0);
    }
    private void awaitDialogPage(int token, int archiveFolder, int polls) {
        handler.postDelayed(() -> {
            if (!valid(token)) return;
            MessagesController mc = getMessagesController();
            if (mc.isLoadingDialogs(archiveFolder)) {
                if (polls >= 25) { partial = true; nextFolder(token, archiveFolder); }
                else awaitDialogPage(token, archiveFolder, polls + 1);
            } else {
                seedKnownChannels(); render(); scanDialogs(token, archiveFolder);
            }
        }, 650);
    }
    private void nextFolder(int token, int folderId) {
        folderPage = 0;
        if (folderId == 0) scanDialogs(token, 1); else startHistory(token);
    }
    private void startHistory(int token) {
        if (!valid(token)) return;
        scanningDialogs = false;
        seedKnownChannels();
        pending.clear(); pending.addAll(channels);
        totalQueued = pending.size(); prioritizePending();
        batchRemaining = BATCH;
        nextHistory(token);
    }
    private void startOlder() {
        if (active || destroyed || !getUserConfig().isClientActivated() || SystemClock.elapsedRealtime() < cooldownUntil) return;
        older = true; pending.clear(); timeouts.clear();
        for (long id : channels) if (olderOffsets.getOrDefault(id, 0) > 0) pending.add(id);
        if (pending.isEmpty()) { notice = "Старіших дописів немає"; render(); return; }
        totalQueued = pending.size(); scanned = failures = protectedSkipped = 0; prioritizePending();
        startBatch();
    }
    private void startBatch() {
        if (active || destroyed || !resumed || pending.isEmpty() || !getUserConfig().isClientActivated()) return;
        if (SystemClock.elapsedRealtime() < cooldownUntil) { notice = "Пауза перед наступними запитами."; render(); scheduleContinuation(0); return; }
        handler.removeCallbacks(continueQueue);
        active = true; generation++; batchRemaining = BATCH; nextHistory(generation);
    }
    private void nextHistory(int token) {
        if (!valid(token)) return;
        if (pending.isEmpty() || batchRemaining <= 0) {
            active = false;
            if (pending.isEmpty()) {
                if (!older) lastRefresh = SystemClock.elapsedRealtime();
                notice = failures > 0 || partial ? "Огляд завершено не повністю — є помилки або недоступні канали." : "Огляд завершено.";
            } else {
                notice = "Наступні канали завантажаться автоматично…";
                scheduleContinuation(BATCH_PAUSE_MS);
            }
            render(); return;
        }
        final long channelId = pending.get(0);
        final TLRPC.Chat c = joinedChannel(channelId);
        batchRemaining--;
        if (c == null) { pending.remove(0); olderOffsets.remove(channelId); index.replaceChannel(channelId, Collections.emptyList()); failures++; handler.postDelayed(() -> nextHistory(token), STEP_MS); return; }
        if (c.noforwards) { pending.remove(0); protectedSkipped++; olderOffsets.remove(channelId); index.replaceChannel(channelId, Collections.emptyList()); handler.postDelayed(() -> nextHistory(token), STEP_MS); return; }
        notice = "Завантаження: " + c.title;
        render();
        TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
        req.peer = MessagesController.getInputPeer(c); req.limit = PER_CHANNEL;
        req.offset_id = older ? olderOffsets.getOrDefault(channelId, 0) : 0;
        final int[] requestToken = new int[1];
        requestToken[0] = getConnectionsManager().sendRequest(req, (response, error) -> handler.post(() -> {
            if (!valid(token) || activeRequest != requestToken[0]) return;
            activeRequest = 0;
            if (error != null) {
                String err = error.text == null ? "" : error.text;
                if (err.contains("FLOOD_WAIT") || err.contains("FLOOD_PREMIUM_WAIT") || error.code == 420) {
                    long seconds = 60;
                    try { seconds = Math.max(60L, Long.parseLong(err.substring(err.lastIndexOf('_')+1))); } catch (Exception ignored) {}
                    cooldownUntil = SystemClock.elapsedRealtime() + Math.min(seconds, Long.MAX_VALUE / 2000L) * 1000L;
                    active = false; notice = "Telegram призупинив запити. Продовження після паузи."; render(); scheduleContinuation(0); return;
                }
                failures++;
                if (err.contains("CHANNEL_PRIVATE") || err.contains("CHANNEL_INVALID")) {
                    olderOffsets.remove(channelId);
                    index.replaceChannel(channelId, Collections.emptyList());
                }
            } else if (response instanceof TLRPC.messages_Messages) {
                TLRPC.messages_Messages result = (TLRPC.messages_Messages) response;
                TLRPC.Chat latestChannel = joinedChannel(channelId);
                List<FeedIndex.Post> fresh = new ArrayList<>();
                if (latestChannel != null && !latestChannel.noforwards) {
                    for (TLRPC.Message m : result.messages) {
                        FeedIndex.Post p = post(latestChannel, m);
                        if (p != null) fresh.add(p);
                    }
                    int minId = Integer.MAX_VALUE;
                    for (TLRPC.Message m : result.messages) if (m.id > 0) minId = Math.min(minId, m.id);
                    if (older) {
                        if (minId < req.offset_id && result.messages.size() >= PER_CHANNEL)
                            olderOffsets.put(channelId, minId);
                        else olderOffsets.put(channelId, 0);
                        index.mergeChannel(channelId, fresh);
                    } else {
                        int newestId = 0;
                        for (TLRPC.Message m : result.messages) newestId = Math.max(newestId, m.id);
                        olderOffsets.put(channelId, FeedIndex.refreshCursor(olderOffsets.get(channelId),
                                newestSeen.getOrDefault(channelId, 0), minId, result.messages.size() >= PER_CHANNEL));
                        newestSeen.put(channelId, newestId);
                        if (result.messages.size() < PER_CHANNEL) {
                            index.replaceChannel(channelId, fresh); olderOffsets.put(channelId, 0);
                        } else index.refreshChannel(channelId, fresh, minId);
                    }
                    scanned++;
                } else index.replaceChannel(channelId, Collections.emptyList());
            } else failures++;
            pending.remove(0); timeouts.remove(channelId);
            render(); handler.postDelayed(() -> nextHistory(token), STEP_MS);
        }));
        activeRequest = requestToken[0];
        getConnectionsManager().bindRequestToGuid(activeRequest, getClassGuid());
        handler.postDelayed(() -> {
            if (!valid(token) || activeRequest != requestToken[0]) return;
            getConnectionsManager().cancelRequest(activeRequest, true); activeRequest = 0;
            int attempts = timeouts.getOrDefault(channelId, 0) + 1;
            timeouts.put(channelId, attempts);
            if (attempts >= 2) {
                pending.remove(0); timeouts.remove(channelId); failures++;
                notice = "Канал не відповідає — перейдемо до наступного.";
                render(); handler.postDelayed(() -> nextHistory(token), STEP_MS);
            } else {
                active = false; cooldownUntil = SystemClock.elapsedRealtime() + NETWORK_RETRY_MS;
                notice = "Мережевий таймаут. Повтор через хвилину."; render(); scheduleContinuation(0);
            }
        }, TIMEOUT_MS);
    }
    private void render() {
        if (adapter == null || destroyed) return;
        int first = list.getFirstVisiblePosition();
        String anchor = first > 0 && first < displayed.size() ? displayed.get(first).key() : null;
        int top = list.getChildCount() > 0 ? list.getChildAt(0).getTop() : 0;
        displayed.clear();
        Set<String> retained = new HashSet<>();
        for (FeedIndex.Post p : index.sorted()) {
            TLRPC.Chat c = joinedChannel(p.channelId);
            if (!p.protectedContent && c != null && !c.noforwards) retained.add(p.key());
        }
        media.keySet().retainAll(retained);
        int selected = folder.getSelectedItemPosition() - 1;
        MessagesController.DialogFilter filter = selected >= 0 && selected < filters.size() ? filters.get(selected) : null;
        String query = search.getText().toString();
        for (FeedIndex.Post p : index.sorted()) {
            TLRPC.Chat chat = joinedChannel(p.channelId);
            if (chat == null) continue;
            TLRPC.Dialog d = getMessagesController().getDialog(-p.channelId);
            if (d == null) continue;
            if (filter != null && !filter.includesDialog(getAccountInstance(), -p.channelId, d)) continue;
            if (unread.isChecked() && p.id <= readMax(p.channelId)) continue;
            FeedIndex.Post visible = chat.noforwards && !p.protectedContent
                ? new FeedIndex.Post(p.channelId, p.id, p.date, p.channel, "", true) : p;
            if (FeedIndex.matches(visible, query)) displayed.add(visible);
        }
        adapter.notifyDataSetChanged();
        if (resumed && !initialReadArmed && !active && pending.isEmpty() && !displayed.isEmpty()) {
            initialReadArmed = true;
            handler.postDelayed(captureInitialRead, 350);
        }
        if (anchor != null) {
            for (int i = 0; i < displayed.size(); i++) if (anchor.equals(displayed.get(i).key())) {
                list.setSelectionFromTop(i, top); break;
            }
        }
        if (swipe != null && !active) swipe.setRefreshing(false);
        refresh.setEnabled(!active);
        boolean hasOlder = false;
        for (int cursor : olderOffsets.values()) if (cursor > 0) { hasOlder = true; break; }
        more.setText(!pending.isEmpty() ? "Продовжити" : "Старіші");
        more.setEnabled(!active && (!pending.isEmpty() || (hasOlder && index.sorted().size() < FeedIndex.MAX_POSTS)));
        more.setAlpha(more.isEnabled() ? 1f : .5f);
        refresh.setAlpha(refresh.isEnabled() ? 1f : .5f);
        status.setText(channels.size() + " каналів · " + displayed.size() + " дописів" + (totalQueued > 0 ? " · опрацьовано " + (totalQueued - pending.size()) + "/" + totalQueued : "") + (protectedSkipped > 0 ? " · захищені " + protectedSkipped : "") + (failures > 0 ? " · помилки: " + failures : "")
            + (partial ? "\nСписок каналів може бути неповним — повторіть оновлення." : "") + "\n" + notice + (!NekoConfig.sendReadMessagePackets.Bool() || getMessagesController().ignoreSetOnline ? "\nАвтоматичне читання призупинено: режим приватності." : "") + (!active && pending.isEmpty() && displayed.isEmpty() && unread.isChecked() ? "\nНемає непрочитаних у завантаженій частині. Зніміть прапорець, щоб побачити всі." : ""));
    }
    private void openOriginal(FeedIndex.Post p) {
        if (joinedChannel(p.channelId) == null) { notice = "Канал більше недоступний."; render(); return; }
        Bundle args = new Bundle(); args.putLong("chat_id", p.channelId); args.putInt("message_id", p.id);
        if (getMessagesController().checkCanOpenChat(args, this)) {
            cancelVisibleReads();
            handler.removeCallbacks(captureInitialRead);
            markViewed(p);
            ChatActivity chat = new ChatActivity(args); chat.setCurrentAccount(getCurrentAccount()); presentFragment(chat);
        }
    }
    private void stop() {
        generation++; active = false; handler.removeCallbacksAndMessages(null);
        if (activeRequest != 0) { getConnectionsManager().cancelRequest(activeRequest, true); activeRequest = 0; }
    }
    @Override public void onPause() {
        super.onPause();
        resumed = false;
        scrollGesture = false;
        scrollState = AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
        cancelVisibleReads();
        handler.removeCallbacks(captureInitialRead);
        handler.removeCallbacks(autoRefresh);
        handler.removeCallbacks(checkReadState);
        handler.removeCallbacks(continueQueue);
        if (swipe != null) swipe.setRefreshing(false);
        if (active) { stop(); notice = "Завантаження призупинено"; }
    }
    @Override public void onResume() {
        super.onResume(); resumed = true;
        if (adapter != null) {
            render();
            if (!initialized || scanningDialogs) { handler.postDelayed(() -> { if (resumed) { initialized = true; startRefresh(); } }, 700); }
            else if (!pending.isEmpty()) scheduleContinuation(700);
            handler.removeCallbacks(autoRefresh); handler.postDelayed(autoRefresh, AUTO_MS);
            handler.removeCallbacks(checkReadState); handler.post(checkReadState);
        }
    }
    @Override public void onFragmentDestroy() {
        destroyed = true; stop(); index.clear(); displayed.clear(); pending.clear(); channels.clear(); media.clear(); olderOffsets.clear(); newestSeen.clear(); readSnapshot.clear(); timeouts.clear();
        super.onFragmentDestroy();
    }
    private class FeedAdapter extends BaseAdapter {
        private final Context ctx;
        FeedAdapter(Context ctx) { this.ctx = ctx; }
        public int getCount() { return displayed.size(); }
        public Object getItem(int i) { return displayed.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View convert, ViewGroup parent) {
            LinearLayout row;
            if (convert instanceof LinearLayout) row = (LinearLayout) convert;
            else {
                row = new LinearLayout(ctx); row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                LinearLayout header = new LinearLayout(ctx); header.setGravity(Gravity.CENTER_VERTICAL);
                BackupImageView avatar = new BackupImageView(ctx); avatar.setRoundRadius(dp(16));
                header.addView(avatar, new LinearLayout.LayoutParams(dp(32), dp(32)));
                TextView heading = new TextView(ctx); heading.setTextSize(13);
                heading.setTypeface(null, android.graphics.Typeface.BOLD);
                LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, -2, 1f); hp.leftMargin = dp(8);
                header.addView(heading, hp);
                TextView body = new TextView(ctx); body.setTextSize(15); body.setPadding(0, dp(6), 0, 0);
                BackupImageView preview = new BackupImageView(ctx); preview.setRoundRadius(dp(8));
                preview.setContentDescription("Медіа — відкрийте оригінал");
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, dp(140)); mp.topMargin = dp(8);
                row.addView(header); row.addView(body); row.addView(preview, mp);
            }
            FeedIndex.Post p = displayed.get(i);
            row.setTag(p.key());
            LinearLayout header = (LinearLayout)row.getChildAt(0);
            BackupImageView avatar = (BackupImageView)header.getChildAt(0), preview = (BackupImageView) row.getChildAt(2);
            TextView heading = (TextView)header.getChildAt(1), body = (TextView)row.getChildAt(1);
            heading.setTextColor(accent()); body.setTextColor(foreground());
            String date = new SimpleDateFormat("dd.MM · HH:mm", new Locale("uk","UA")).format(new Date(p.date * 1000L));
            TLRPC.Dialog dialog = getMessagesController().getDialog(-p.channelId);
            boolean isUnread = dialog != null && p.id > readMax(p.channelId);
            heading.setText((isUnread ? "● " : "") + p.channel + " · " + date);
            TLRPC.Chat c = joinedChannel(p.channelId);
            avatar.clearImage();
            if (c != null) {
                AvatarDrawable initials = new AvatarDrawable(); initials.setInfo(getCurrentAccount(), c);
                avatar.getImageReceiver().setCurrentAccount(getCurrentAccount()); avatar.setForUserOrChat(c, initials);
            }
            preview.clearImage(); preview.setVisibility(View.GONE);
            MediaPreview m = c == null || c.noforwards || p.protectedContent ? null : media.get(p.key());
            if (m != null && m.location != null) {
                preview.getImageReceiver().setCurrentAccount(getCurrentAccount());
                preview.setImage(m.location, "320_140", (android.graphics.drawable.Drawable)null, m.parent);
                preview.setVisibility(View.VISIBLE);
                preview.setContentDescription(m.video ? "Відео — відкрийте оригінал" : "Фото — відкрийте оригінал");
            }
            body.setText(p.protectedContent ? "Захищений допис — відкрити в каналі" :
                    (m != null && m.video ? "▶ Відео\n" : "") + p.text);
            return row;
        }
    }
}
