package tw.nekomimi.nekogram.kvarta.hub;

import static org.telegram.messenger.AndroidUtilities.dp;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.text.SimpleDateFormat;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

/** In-process native NovagramX fragment. External app notifications only. */
public final class KvartaHubFragment extends BaseFragment {
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final ArrayList<HubIndex.Entry> rows=new ArrayList<>();
    private ListView list;
    private Adapter adapter;
    private TextView status,undo;
    private Button opt;
    private Context ctx;
    private long revision=-1;
    private boolean resumed,starred,closed;
    private String filter="",query="";
    private HubIndex.Entry removed;
    private final Runnable tick=new Runnable(){@Override public void run(){if(!resumed)return;update(false);timer.postDelayed(this,1000);}};

    /** Used by the main tab to display count of current available records, not unread count. */
    public static int count(){return HubListener.INDEX.size(System.currentTimeMillis());}
    private int ink(){return Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);}
    private int muted(){return Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);}
    private int surface(){return Theme.getColor(Theme.key_windowBackgroundWhite);}
    private int back(){return Theme.getColor(Theme.key_windowBackgroundGray);}
    private int accent(){return Theme.getColor(Theme.key_windowBackgroundWhiteBlueText);}
    private GradientDrawable pill(int fill,int radius){GradientDrawable g=new GradientDrawable();g.setColor(fill);g.setCornerRadius(dp(radius));return g;}
    private LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView text(Context c,String s,int size,int color,boolean bold){TextView t=new TextView(c);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private Button button(String title,Runnable action){Button b=new Button(ctx);b.setAllCaps(false);b.setText(title);b.setTextColor(accent());b.setOnClickListener(v->action.run());return b;}
    @Override public View createView(Context c){
        ctx=c;closed=false;
        actionBar.setTitle("KVARTA Hub");
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){@Override public void onItemClick(int id){if(id==-1)finishFragment();}});
        LinearLayout root=column(c);root.setBackgroundColor(back());root.setFocusableInTouchMode(true);
        LinearLayout control=column(c);control.setPadding(dp(14),dp(10),dp(14),dp(6));control.setBackgroundColor(surface());
        LinearLayout header=row(c);
        status=text(c,"",13,muted(),false);header.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        opt=button("Опції",this::options);header.addView(opt,new LinearLayout.LayoutParams(-2,-2));add(control,header);
        TextView desc=text(c,"Viber · WhatsApp",20,ink(),true);add(control,desc);
        TextView nativeLink=text(c,"‹ Telegram — нативні чати",14,accent(),true);
        nativeLink.setPadding(0,dp(10),0,dp(8));nativeLink.setOnClickListener(v->finishFragment());add(control,nativeLink);
        EditText search=new EditText(c);search.setSingleLine();search.setHint("Пошук сповіщень");search.setTextColor(ink());search.setHintTextColor(muted());search.setText(query);add(control,search);
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){query=s.toString();update(true);}public void afterTextChanged(Editable e){}});
        LinearLayout filters=row(c);
        for(String brand:new String[]{"Усі","Viber","WhatsApp","★"}){
            Button b=button(brand,()->{starred=brand.equals("★");filter=brand.equals("Усі")||starred?"":brand;update(true);});
            b.setTextSize(12);b.setPadding(dp(2),0,dp(2),0);filters.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        }
        add(control,filters);
        add(root,control);
        list=new ListView(c);list.setDivider(null);list.setClipToPadding(false);
        list.setPadding(dp(10),dp(6),dp(10),dp(6));adapter=new Adapter();list.setAdapter(adapter);
        list.setOnItemClickListener((p,v,pos,id)->{if(pos>=0&&pos<rows.size())actions(rows.get(pos).key);});
        list.setOnItemLongClickListener((p,v,pos,id)->{if(pos>=0&&pos<rows.size())hide(rows.get(pos).key);return true;});
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        undo=text(c,"Скасувати видалення",15,accent(),true);undo.setGravity(Gravity.CENTER);undo.setPadding(dp(12),dp(14),dp(12),dp(14));undo.setBackgroundColor(surface());undo.setVisibility(View.GONE);
        undo.setOnClickListener(v->{if(!HubListener.INDEX.undo(removed))toast("Сповіщення змінилося або вже недоступне");removed=null;undo.setVisibility(View.GONE);update(true);});
        add(root,undo);
        fragmentView=root;update(true);return root;
    }
    @Override public void onResume(){super.onResume();resumed=true;HubListener.sync();update(true);timer.removeCallbacks(tick);timer.post(tick);}
    @Override public void onPause(){resumed=false;timer.removeCallbacks(tick);super.onPause();}
    @Override public void onFragmentDestroy(){closed=true;resumed=false;timer.removeCallbacksAndMessages(null);removed=null;rows.clear();ctx=null;super.onFragmentDestroy();}
    private void update(boolean force){
        if(ctx==null||status==null||adapter==null)return;
        boolean enabled=HubListener.enabled(ctx);
        String state=!enabled?"Обробку вимкнено":HubListener.connected()?"● Підключено":"○ Потрібен доступ Android";
        List<HubIndex.Entry> all=HubListener.INDEX.list(System.currentTimeMillis(),filter,query,starred);
        status.setText(state+" · "+all.size());
        long r=HubListener.INDEX.revision();
        if(!force&&r==revision)return;
        revision=r;rows.clear();rows.addAll(all);adapter.notifyDataSetChanged();
    }
    private void toast(String s){if(ctx!=null)Toast.makeText(ctx,s,Toast.LENGTH_LONG).show();}
    private Activity parent(){return getParentActivity();}
    private void options(){
        Activity a=parent();if(a==null)return;
        SharedPreferences p=a.getSharedPreferences("kvarta_hub",0);
        LinearLayout box=column(a);box.setPadding(dp(18),dp(8),dp(18),dp(8));
        TextView explanation=text(a,"Лише доступні сповіщення. Дані зберігаються тільки в пам’яті процесу. Зовнішні сповіщення належать пристрою, а не конкретному Telegram-акаунту.",14,muted(),false);add(box,explanation);
        CheckBox enabled=new CheckBox(a);enabled.setText("Обробляти сповіщення");enabled.setChecked(p.getBoolean("enabled",false));add(box,enabled);
        CheckBox vb=new CheckBox(a);vb.setText("Viber");vb.setChecked(p.getBoolean("Viber",true));add(box,vb);
        CheckBox wa=new CheckBox(a);wa.setText("WhatsApp / Business");wa.setChecked(p.getBoolean("WhatsApp",true));add(box,wa);
        new AlertDialog.Builder(a).setTitle("KVARTA Hub · приватність").setView(box)
            .setNegativeButton("Скасувати",null)
            .setNeutralButton("Доступ Android",(d,w)->{
                // Explicit opt-in still required via save.
                access();
            })
            .setPositiveButton("Зберегти",(d,w)->{
                p.edit().putBoolean("enabled",enabled.isChecked()).putBoolean("Viber",vb.isChecked()).putBoolean("WhatsApp",wa.isChecked()).apply();
                if(!enabled.isChecked()){HubListener.stopped();removed=null;if(undo!=null)undo.setVisibility(View.GONE);}
                else{HubListener.sync();if(!HubListener.connected())access();}
                update(true);
            }).show();
    }
    private void access(){Activity a=parent();if(a!=null)try{a.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));}catch(Exception e){toast("Відкрийте доступ до сповіщень у налаштуваннях Android");}}
    private void launch(String pkg){Activity a=parent();if(a==null)return;try{Intent i=a.getPackageManager().getLaunchIntentForPackage(pkg);if(i==null){toast("Месенджер недоступний");return;}a.startActivity(i);}catch(Exception e){toast("Не вдалося відкрити месенджер");}}
    private void hide(String key){removed=HubListener.INDEX.hide(key);if(removed!=null){undo.setVisibility(View.VISIBLE);update(true);}}
    private void actions(String key){
        Activity a=parent();HubIndex.Entry e=HubListener.INDEX.get(key);if(a==null||e==null)return;
        List<String> labels=new ArrayList<>();List<Runnable> tasks=new ArrayList<>();
        if(HubListener.canOpen(key)){labels.add("Відкрити повідомлення");tasks.add(()->{if(!HubListener.open(a,key)){toast("Дія недоступна — відкриваю месенджер");launch(e.pkg);}else toast("Запит передано. Якщо чат не відкрився, виберіть «Відкрити месенджер».");});}
        labels.add("Відкрити "+HubIndex.brand(e.pkg));tasks.add(()->launch(e.pkg));
        if(HubListener.replyAction(key)!=null){labels.add("Швидка відповідь");tasks.add(()->reply(key));}
        labels.add(e.star?"Зняти позначку важливого":"Позначити важливим");tasks.add(()->{HubListener.INDEX.star(key);update(true);});
        if(!e.redacted){
            labels.add("Копіювати текст");tasks.add(()->withText(key,s->{android.content.ClipboardManager clip=(android.content.ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE);if(clip!=null){ClipData data=ClipData.newPlainText("KVARTA Hub",s);if(Build.VERSION.SDK_INT>=33){PersistableBundle extras=new PersistableBundle();extras.putBoolean("android.content.extra.IS_SENSITIVE",true);data.getDescription().setExtras(extras);}clip.setPrimaryClip(data);toast("Скопійовано");}}));
            labels.add("Поділитися");tasks.add(()->withText(key,s->a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,s),"Поділитися"))));
            labels.add("HAE AI — аналіз / переклад");tasks.add(()->ai(key));
        }
        labels.add("Видалити з Hub");tasks.add(()->hide(key));
        labels.add("Прибрати системне сповіщення");tasks.add(()->new AlertDialog.Builder(a).setTitle("Прибрати зі шторки Android?").setMessage("Оригінальне повідомлення в месенджері не видаляється.").setNegativeButton("Скасувати",null).setPositiveButton("Прибрати",(d,w)->{if(HubListener.dismiss(key))toast("Запит на прибирання передано Android");else toast("Сповіщення недоступне");}).show());
        new AlertDialog.Builder(a).setTitle(e.title).setItems(labels.toArray(new String[0]),(d,w)->tasks.get(w).run()).setNegativeButton("Закрити",null).show();
    }
    private interface TextAction{void call(String s);}
    private void withText(String key,TextAction action){HubIndex.Entry current=HubListener.INDEX.get(key);if(current==null||current.redacted){toast("Текст недоступний");return;}action.call(current.body);}
    private void reply(String key){Activity a=parent();if(a==null)return;EditText input=new EditText(a);input.setHint("Ваша відповідь");new AlertDialog.Builder(a).setTitle("Надіслати відповідь").setView(input).setNegativeButton("Скасувати",null).setPositiveButton("Надіслати",(d,w)->toast(HubListener.reply(a,key,input.getText().toString())?"Дію передано месенджеру":"Відповідь недоступна — відкрийте чат")).show();}
    private void ai(String key){
        Activity a=parent();HubIndex.Entry selected=HubListener.INDEX.get(key);if(a==null||selected==null||selected.redacted)return;
        String[] choices={"Коротке резюме українською","Переклад українською","Переклад англійською","Переклад німецькою"};
        String[] prompts={"Summarize concisely in Ukrainian.","Translate into Ukrainian.","Translate into English.","Translate into German."};
        new AlertDialog.Builder(a).setTitle("HAE AI").setItems(choices,(d,w)->credentials(selected,prompts[w])).setNegativeButton("Скасувати",null).show();
    }
    private void credentials(HubIndex.Entry selected,String prompt){
        Activity a=parent();if(a==null)return;
        LinearLayout box=column(a);box.setPadding(dp(18),0,dp(18),0);
        EditText model=new EditText(a);model.setHint("Точний ID моделі");add(box,model);
        EditText token=new EditText(a);token.setHint("API-ключ HAE");token.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);add(box,token);
        new AlertDialog.Builder(a).setTitle("Передати вибраний текст локальному HAE?").setMessage("127.0.0.1:8080 · ключ не зберігається.").setView(box).setNegativeButton("Скасувати",null).setPositiveButton("Підтвердити",(d,w)->{
            String m=model.getText().toString().trim(),k=token.getText().toString();token.setText("");
            if(m.isEmpty()){toast("Укажіть ID моделі");return;}
            HubIndex.Entry current=HubListener.INDEX.get(selected.key);
            if(current==null||current.redacted||current.time!=selected.time||!current.body.equals(selected.body)){toast("Сповіщення змінилося — виберіть його ще раз");return;}
            withText(selected.key,s->{toast("HAE: обробка…");new Thread(()->{
                try{String result=HubAi.request(s,prompt,m,k);timer.post(()->{if(!closed&&resumed&&parent()!=null)new AlertDialog.Builder(parent()).setTitle("HAE AI").setMessage(result).setPositiveButton("Готово",null).show();});}
                catch(Exception e){timer.post(()->{if(!closed&&resumed)toast("HAE недоступний або невірні налаштування");});}
            },"kvarta-hub-hae").start();});
        }).show();
    }
    private final class Adapter extends BaseAdapter{
        @Override public int getCount(){return rows.isEmpty()?1:rows.size();}
        @Override public Object getItem(int pos){return rows.isEmpty()?null:rows.get(pos);}
        @Override public long getItemId(int pos){return pos;}
        @Override public boolean isEnabled(int pos){return !rows.isEmpty();}
        @Override public View getView(int pos,View old,ViewGroup group){
            if(rows.isEmpty()){TextView empty=text(ctx,"Немає доступних сповіщень.\n\nУвімкніть Hub в Опціях, дозволіть доступ Android та отримайте нове повідомлення Viber або WhatsApp.",15,muted(),false);empty.setPadding(dp(18),dp(24),dp(18),dp(24));return empty;}
            HubIndex.Entry e=rows.get(pos);
            LinearLayout wrap=column(ctx);wrap.setPadding(0,dp(4),0,dp(4));
            LinearLayout card=row(ctx);card.setPadding(dp(12),dp(14),dp(12),dp(14));card.setBackground(pill(surface(),16));add(wrap,card);
            String brand=HubIndex.brand(e.pkg);
            TextView avatar=text(ctx,brand.substring(0,1),20,Color.WHITE,true);avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(pill(Color.parseColor(brand.equals("Viber")?"#735DC2":"#268466"),13));card.addView(avatar,new LinearLayout.LayoutParams(dp(44),dp(44)));
            LinearLayout info=column(ctx);info.setPadding(dp(12),0,dp(6),0);
            add(info,text(ctx,brand+" · "+new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date(e.time)),12,muted(),true));
            TextView title=text(ctx,e.title.trim().isEmpty()?brand:e.title,16,ink(),true);title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);add(info,title);
            TextView body=text(ctx,e.redacted?"🔒 Вміст приховано Android":e.body,14,muted(),false);body.setMaxLines(3);body.setEllipsize(TextUtils.TruncateAt.END);add(info,body);
            card.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView star=text(ctx,e.star?"★":"☆",24,accent(),true);star.setContentDescription("Важливе");star.setPadding(dp(8),dp(8),dp(8),dp(8));card.addView(star);star.setOnClickListener(v->{HubListener.INDEX.star(e.key);update(true);});
            card.setOnClickListener(v->actions(e.key));card.setOnLongClickListener(v->{hide(e.key);return true;});
            card.setOnTouchListener(new View.OnTouchListener(){float x,y;boolean swiping;public boolean onTouch(View v,MotionEvent event){
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:x=event.getX();y=event.getY();swiping=false;return false;
                    case MotionEvent.ACTION_MOVE:float dx=event.getX()-x,dy=event.getY()-y;if(dx<-dp(28)&&Math.abs(dx)>Math.abs(dy)*1.8f){swiping=true;v.getParent().requestDisallowInterceptTouchEvent(true);v.setTranslationX(Math.max(-dp(80),dx));return true;}return swiping;
                    case MotionEvent.ACTION_UP:case MotionEvent.ACTION_CANCEL:boolean success=swiping&&event.getActionMasked()==MotionEvent.ACTION_UP&&event.getX()-x<-dp(75);v.setTranslationX(0);v.getParent().requestDisallowInterceptTouchEvent(false);if(success){hide(e.key);return true;}return swiping;
                    default:return false;
                }
            }});
            return wrap;
        }
    }
}
