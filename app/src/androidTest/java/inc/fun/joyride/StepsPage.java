package inc.fun.joyride;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** Buttons and fields for tests/fake-gemini.mjs. It writes down what was really pressed. In Java, because an app that
 * starts from the test package alone has no Kotlin library. */
public class StepsPage extends Activity {
    private int page = 1;

    private void saw(String what) { Log.i("StepsPage", what); }

    private Button button(LinearLayout in, String words, String what, Runnable then) {
        Button button = new Button(this);
        button.setText(words);
        button.setAllCaps(false);
        button.setOnClickListener(v -> { saw(what); if (then != null) then.run(); });
        in.addView(button);
        return button;
    }

    private EditText field(LinearLayout in, String hint, int type, int action, String what) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(type);
        field.setImeOptions(action);
        field.setOnEditorActionListener((view, done, event) -> { saw(what + " " + field.getText()); return true; });
        in.addView(field);
        return field;
    }

    /** What an app shows long after it was asked for. The steps usually give a page 5 s, and this one takes 7. */
    private void late() {
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setPadding(40, 200, 40, 40);
        LinearLayout found = new LinearLayout(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        TextView moving = new TextView(this);
        ProgressBar turning = new ProgressBar(this);
        turning.setVisibility(View.GONE);
        button(all, "돌아가는 찾기", "late turning", () -> {
            turning.setVisibility(View.VISIBLE);
            all.postDelayed(() -> { turning.setVisibility(View.GONE); button(found, "찾은 사진", "found turning", null); }, 7000);
        });
        button(all, "쌓이는 찾기", "late growing", () -> {
            for (int i = 1; i <= 11; i++) {
                String words = "가져온 것 " + i;
                all.postDelayed(() -> { TextView one = new TextView(this); one.setText(words); list.addView(one); }, i * 600L);
            }
            all.postDelayed(() -> button(found, "쌓인 사진", "found growing", null), 7000);
        });
        button(all, "광고 켜기", "moving", () -> {
            Runnable[] turn = new Runnable[1];
            int[] n = {0};
            turn[0] = () -> { moving.setText("광고 " + ++n[0]); all.postDelayed(turn[0], 300); };
            turn[0].run();
        });
        all.addView(found);
        all.addView(turning, new LinearLayout.LayoutParams(120, 120));
        all.addView(moving);
        all.addView(list);
        setContentView(all);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String words = getIntent().getStringExtra("private");
        if (words != null) {
            // A page in a color that nothing else has, so that a picture of it can be told from all others.
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(60, 400, 60, 60);
            page.setBackgroundColor(0xffff00ff);
            page.setOnClickListener(v -> saw("private page pressed"));
            for (String line : words.split("/")) {
                TextView text = line.startsWith("?") ? new EditText(this) : new TextView(this);
                if (line.startsWith("?")) text.setHint(line.substring(1)); else text.setText(line);
                if (line.startsWith("?*")) {
                    text.setHint("암호");
                    text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    text.requestFocus();
                }
                text.setTextSize(24);
                page.addView(text);
            }
            setContentView(page);
            return;
        }
        if (getIntent().hasExtra("touches")) {
            // An empty page that shows and writes down where every finger went down.
            FrameLayout sheet = new FrameLayout(this);
            sheet.setBackgroundColor(0xffeef2f7);
            sheet.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    saw("touch " + Math.round(e.getRawX()) + " " + Math.round(e.getRawY()));
                    View dot = new View(this);
                    dot.setBackgroundColor(0xffd0402b);
                    FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(18, 18);
                    at.leftMargin = Math.round(e.getX()) - 9;
                    at.topMargin = Math.round(e.getY()) - 9;
                    sheet.addView(dot, at);
                }
                return true;
            });
            setContentView(sheet);
            return;
        }
        if (getIntent().hasExtra("late")) { late(); return; }
        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setPadding(40, 200, 40, 40);
        TextView title = new TextView(this);
        title.setText("1쪽");
        title.setTextSize(20);
        all.addView(title);
        field(all, "검색어 입력", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH, "search");
        EditText message = field(all, "메시지", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND, "enter-sent");
        // Android blacks out a page with a password field while the screen is shared, so it stays away until the end.
        EditText secret = field(all, "비밀번호", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, EditorInfo.IME_ACTION_DONE, "password");
        secret.setVisibility(View.GONE);
        LinearLayout row = new LinearLayout(this);
        all.addView(row);
        button(row, "추가", "add 1", null);
        button(row, "추가", "add 2", null);
        // The next page needs a moment, and it has a button with the same words.
        button(row, "다음", "next", null).setOnClickListener(v -> {
            saw("next on page " + page);
            v.postDelayed(() -> title.setText(++page + "쪽"), 700);
        });
        button(row, "흐린 버튼", "disabled", null).setEnabled(false);
        LinearLayout second = new LinearLayout(this);
        all.addView(second);
        // The row above is full. What comes later has a row of its own, or it would stand outside the screen.
        LinearLayout late = new LinearLayout(this);
        all.addView(late);
        button(second, "전송", "sent", null).setOnClickListener(v -> saw("sent " + message.getText()));
        button(second, "정리", "tidy", () -> new AlertDialog.Builder(this).setMessage("사진 3장을 삭제할까요?")
            .setNegativeButton("취소", (d, w) -> saw("kept")).setPositiveButton("확인", (d, w) -> saw("deleted")).show());
        button(second, "천천히", "slow", null).setOnClickListener(v -> {
            saw("slow");
            v.postDelayed(() -> button(late, "나왔어요", "came", null), 4000);
        });
        // It works, but like many apps it never tells Accessibility that it was pressed.
        TextView mute = new TextView(this);
        mute.setText("말없는 단추");
        mute.setPadding(20, 30, 20, 30);
        mute.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { saw("mute"); title.setText("바뀐 쪽"); }
            return true;
        });
        second.addView(mute);
        button(second, "로그인", "login", () -> secret.setVisibility(View.VISIBLE));
        FrameLayout pile = new FrameLayout(this);
        TextView under = new TextView(this);
        under.setPadding(40, 40, 40, 40);
        under.setText("숨은 버튼");
        under.setOnClickListener(v -> saw("covered"));
        pile.addView(under);
        View over = new View(this);
        over.setBackgroundColor(0xffcccccc);
        over.setOnClickListener(v -> saw("cover"));
        pile.addView(over, new FrameLayout.LayoutParams(700, 130));
        all.addView(pile);
        button(all, "예약 취소", "cancelled", null);
        for (int i = 1; i <= 30; i++) button(all, i == 30 ? "맨 아래 항목" : "항목 " + i, "item " + i, null);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(all);
        setContentView(scroll);
    }
}
