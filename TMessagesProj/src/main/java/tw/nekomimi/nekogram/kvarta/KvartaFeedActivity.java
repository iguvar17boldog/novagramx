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
import java.text.DateFormat;
import java.util.*;

/** User-opened channel previews, not Telegram Premium News or an AI ingestion system. */
public final class KvartaFeedActivity extends BaseFragment {
    private static final int BATCH = 25, PER_CHANNEL = 5, PAGE_CAP = 6;
    private static final long STEP_MS = 850, TIMEOUT_MS = 25000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FeedIndex index = new FeedIndex();
    private final List<Long> pending = new ArrayList<>();
    private final Set<Long> channels = new LinkedHashSet<>();
    private final List<MessagesController.DialogFilter> filters = new ArrayList<>();
    private final List<FeedIndex.Post> displayed = new ArrayList<>();
    private ListView list;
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
        actionBar.setTitle("KVARTA Feed R0.2");
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(12), dp(6), dp(12), dp(4));
        root.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        folder = new Spinner(context);
        folder.setContentDescription("Папка каналів");
        controls.addView(folder, new LinearLayout.LayoutParams(-1, -2));
        search = new EditText(context);
        search.setSingleLine(true);
        search.setHint("Пошук за каналом або текстом");
        search.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        search.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        controls.addView(search, new LinearLayout.LayoutParams(-1, -2));
        unread = new CheckBox(context);
        unread.setText("Лише непрочитані");
        unread.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        controls.addView(unread);
        LinearLayout buttons = new LinearLayout(context);
        refresh = new Button(context); refresh.setText("Оновити");
        more = new Button(context); more.setText("Ще канали");
        buttons.addView(refresh, new LinearLayout.LayoutParams(0, -2, 1f));
        buttons.addView(more, new LinearLayout.LayoutParams(0, -2, 1f));
        controls.addView(buttons);
        status = new TextView(context); status.setTextSize(12);
        status.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        controls.addView(status, new LinearLayout.LayoutParams(-1, -2));
        list = new ListView(context);
        list.setDividerHeight(dp(1));
        adapter = new FeedAdapter(context);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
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
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { render(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        refresh.setOnClickListener(v -> startRefresh());
        more.setOnClickListener(v -> startBatch());
        fragmentView = root;
        populateFilters(context);
        seedKnownChannels();
        notice = "Попередній перегляд кешу. Натисніть Оновити для синхронізації.";
        render();
        return fragmentView;
    }
    private void populateFilters(Context ctx) {
        filters.clear();
        List<String> names = new ArrayList<>();
        names.add("Усі підписані канали");
        for (MessagesController.DialogFilter f : getMessagesController().getDialogFilters()) {
            if (f.id == 0 || f.locked || f.name == null || f.name.trim().isEmpty()) continue;
            filters.add(f); names.add(f.name);
        }
        ArrayAdapter<String> a = new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_item, names);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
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
        return new FeedIndex.Post(c.id, message.id, message.date, c.title, content, restricted);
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
                FeedIndex.Post p = m == null ? null : post(c, m.messageOwner);
                if (p != null) index.upsert(p);
            }
        }
        index.retainChannels(channels);
    }
    private void startRefresh() {
        if (active || destroyed || !getUserConfig().isClientActivated()) return;
        if (SystemClock.elapsedRealtime() < cooldownUntil) { notice = "Пауза після FLOOD_WAIT; повторіть пізніше."; render(); return; }
        active = true; generation++; partial = false; scanned = failures = folderPage = protectedSkipped = 0;
        pending.clear(); index.clear();
        seedKnownChannels();
        notice = "Оновлення списку каналів…";
        render();
        scanDialogs(generation, 0);
    }
    private void scanDialogs(int token, int archiveFolder) {
        if (!valid(token)) return;
        MessagesController mc = getMessagesController();
        // Use the existing dialog loader so pagination and cache remain consistent with Telegram.
        if (archiveFolder == 1 && mc.dialogs_dict.get(DialogObject.makeFolderDialogId(1)) == null
                && mc.getDialogs(1).isEmpty()) { startHistory(token); return; }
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
        seedKnownChannels();
        pending.clear(); pending.addAll(channels);
        batchRemaining = BATCH;
        nextHistory(token);
    }
    private void startBatch() {
        if (active || destroyed || pending.isEmpty() || !getUserConfig().isClientActivated()) return;
        if (SystemClock.elapsedRealtime() < cooldownUntil) { notice = "Пауза після FLOOD_WAIT; повторіть пізніше."; render(); return; }
        active = true; generation++; batchRemaining = BATCH; nextHistory(generation);
    }
    private void nextHistory(int token) {
        if (!valid(token)) return;
        if (pending.isEmpty() || batchRemaining <= 0) {
            active = false;
            notice = pending.isEmpty() ? "Огляд завершено." : "Показано частину історій. Натисніть Ще канали.";
            render(); return;
        }
        final long channelId = pending.remove(0);
        final TLRPC.Chat c = joinedChannel(channelId);
        batchRemaining--;
        if (c == null) { index.replaceChannel(channelId, Collections.emptyList()); failures++; handler.postDelayed(() -> nextHistory(token), STEP_MS); return; }
        if (c.noforwards) { protectedSkipped++; handler.postDelayed(() -> nextHistory(token), STEP_MS); return; }
        notice = "Завантаження: " + c.title;
        render();
        TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
        req.peer = MessagesController.getInputPeer(c); req.limit = PER_CHANNEL;
        final int[] requestToken = new int[1];
        requestToken[0] = getConnectionsManager().sendRequest(req, (response, error) -> handler.post(() -> {
            if (!valid(token) || activeRequest != requestToken[0]) return;
            activeRequest = 0;
            if (error != null) {
                failures++;
                String err = error.text == null ? "" : error.text;
                if (err.contains("FLOOD_WAIT") || err.contains("FLOOD_PREMIUM_WAIT") || error.code == 420) {
                    long seconds = 60;
                    try { seconds = Math.max(60L, Long.parseLong(err.substring(err.lastIndexOf('_')+1))); } catch (Exception ignored) {}
                    cooldownUntil = SystemClock.elapsedRealtime() + Math.min(seconds, 86400L) * 1000L;
                    pending.add(0, channelId); active = false; notice = "Telegram призупинив запити. Повторіть після паузи."; render(); return;
                }
                if (err.contains("CHANNEL_PRIVATE") || err.contains("CHANNEL_INVALID")) {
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
                    index.replaceChannel(channelId, fresh); scanned++;
                } else index.replaceChannel(channelId, Collections.emptyList());
            } else failures++;
            render(); handler.postDelayed(() -> nextHistory(token), STEP_MS);
        }));
        activeRequest = requestToken[0];
        getConnectionsManager().bindRequestToGuid(activeRequest, getClassGuid());
        handler.postDelayed(() -> {
            if (!valid(token) || activeRequest != requestToken[0]) return;
            getConnectionsManager().cancelRequest(activeRequest, true); activeRequest = 0;
            pending.add(0, channelId); failures++; active = false; notice = "Мережевий таймаут. Повторіть Ще канали."; render();
        }, TIMEOUT_MS);
    }
    private void render() {
        if (adapter == null || destroyed) return;
        displayed.clear();
        int selected = folder.getSelectedItemPosition() - 1;
        MessagesController.DialogFilter filter = selected >= 0 && selected < filters.size() ? filters.get(selected) : null;
        String query = search.getText().toString();
        for (FeedIndex.Post p : index.sorted()) {
            TLRPC.Chat chat = joinedChannel(p.channelId);
            if (chat == null) continue;
            TLRPC.Dialog d = getMessagesController().getDialog(-p.channelId);
            if (d == null) continue;
            if (filter != null && !filter.includesDialog(getAccountInstance(), -p.channelId, d)) continue;
            if (unread.isChecked() && p.id <= d.read_inbox_max_id) continue;
            FeedIndex.Post visible = chat.noforwards && !p.protectedContent
                ? new FeedIndex.Post(p.channelId, p.id, p.date, p.channel, "", true) : p;
            if (FeedIndex.matches(visible, query)) displayed.add(visible);
        }
        adapter.notifyDataSetChanged();
        refresh.setEnabled(!active);
        more.setEnabled(!active && !pending.isEmpty());
        status.setText("Канали: " + channels.size() + " · історії: " + scanned + " · залишилось: " + pending.size()
            + " · захищені: " + protectedSkipped + " · дописи: " + displayed.size() + (failures > 0 ? " · помилки: " + failures : "")
            + (partial ? "\nСписок каналів може бути неповним — повторіть оновлення." : "") + "\n" + notice);
    }
    private void openOriginal(FeedIndex.Post p) {
        if (joinedChannel(p.channelId) == null) { notice = "Канал більше недоступний."; render(); return; }
        Bundle args = new Bundle(); args.putLong("chat_id", p.channelId); args.putInt("message_id", p.id);
        if (getMessagesController().checkCanOpenChat(args, this)) {
            ChatActivity chat = new ChatActivity(args); chat.setCurrentAccount(getCurrentAccount()); presentFragment(chat);
        }
    }
    private void stop() {
        generation++; active = false; handler.removeCallbacksAndMessages(null);
        if (activeRequest != 0) { getConnectionsManager().cancelRequest(activeRequest, true); activeRequest = 0; }
    }
    @Override public void onPause() {
        super.onPause();
        if (active) { stop(); notice = "Завантаження зупинено. Натисніть Оновити."; }
    }
    @Override public void onResume() { super.onResume(); if (adapter != null) render(); }
    @Override public void onFragmentDestroy() {
        destroyed = true; stop(); index.clear(); displayed.clear(); pending.clear(); channels.clear();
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
                row.setPadding(dp(14), dp(12), dp(14), dp(12));
                TextView heading = new TextView(ctx); heading.setTextSize(14); heading.setTypeface(null, android.graphics.Typeface.BOLD);
                TextView body = new TextView(ctx); body.setTextSize(16); body.setPadding(0, dp(5), 0, 0);
                row.addView(heading); row.addView(body);
            }
            FeedIndex.Post p = displayed.get(i);
            TextView heading = (TextView) row.getChildAt(0), body = (TextView) row.getChildAt(1);
            heading.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));
            body.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            String date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(p.date * 1000L));
            heading.setText(p.channel + " · " + date);
            body.setText(p.protectedContent ? "Захищений допис — відкрити в каналі" : p.text);
            return row;
        }
    }
}
