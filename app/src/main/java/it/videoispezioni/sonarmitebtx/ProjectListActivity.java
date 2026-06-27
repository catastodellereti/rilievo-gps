package it.videoispezioni.sonarmitebtx;

import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.List;

import it.videoispezioni.sonarmitebtx.model.Project;

public class ProjectListActivity extends AppCompatActivity {

    private List<Project> projects;
    private LinearLayout projectList;
    private TextView emptyHint;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_project_list);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        projectList = findViewById(R.id.projectList);
        emptyHint   = findViewById(R.id.emptyHint);

        FloatingActionButton fab = findViewById(R.id.fab);
        fab.setOnClickListener(v -> showCreateDialog());

        applyInsets(toolbar, fab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        projects = ProjectStore.load(this);
        buildList();
    }

    private void buildList() {
        projectList.removeAllViews();
        if (projects.isEmpty()) {
            emptyHint.setVisibility(android.view.View.VISIBLE);
            return;
        }
        emptyHint.setVisibility(android.view.View.GONE);
        for (Project p : projects) projectList.addView(buildCard(p));
    }

    private MaterialCardView buildCard(Project p) {
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(8);
        card.setLayoutParams(cardLp);
        card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.surface));
        card.setStrokeColor(ContextCompat.getColor(this, R.color.outline));
        card.setStrokeWidth(dp(1));
        card.setRadius(dp(14));
        card.setCardElevation(0);
        card.setContentPadding(dp(14), dp(10), dp(8), dp(10));

        // Riga orizzontale: testo a sinistra, pulsanti a destra
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        // Colonna testo (cresce)
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvName = new TextView(this);
        tvName.setText(p.name);
        tvName.setTextColor(ContextCompat.getColor(this, R.color.text));
        tvName.setTextSize(15f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setMaxLines(1);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(tvName);

        int n = p.orders.size();
        String info = ProjectStore.formatDate(p.createdMs) + "  ·  "
                + (n == 0 ? "nessun OdL" : n + (n == 1 ? " OdL" : " OdL"));
        TextView tvInfo = new TextView(this);
        tvInfo.setText(info);
        tvInfo.setTextColor(ContextCompat.getColor(this, R.color.muted));
        tvInfo.setTextSize(11f);
        tvInfo.setPadding(0, dp(2), 0, 0);
        col.addView(tvInfo);

        row.addView(col);

        // Pulsanti icona
        row.addView(makeIconBtn(R.drawable.ic_delete, R.color.bad,    "Elimina", () -> confirmDeleteProject(p)));
        row.addView(makeIconBtn(R.drawable.ic_open,   R.color.accent, "Apri",    () -> openProject(p)));

        card.addView(row);
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openProject(p));
        return card;
    }

    private ImageButton makeIconBtn(int drawableRes, int colorRes, String desc, Runnable action) {
        ImageButton btn = new ImageButton(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        lp.setMarginStart(dp(4));
        btn.setLayoutParams(lp);
        btn.setBackgroundResource(android.R.color.transparent);
        btn.setImageResource(drawableRes);
        btn.setColorFilter(ContextCompat.getColor(this, colorRes), PorterDuff.Mode.SRC_IN);
        btn.setContentDescription(desc);
        btn.setOnClickListener(v -> action.run());
        return btn;
    }

    private void openProject(Project p) {
        Intent i = new Intent(this, WorkOrderListActivity.class);
        i.putExtra(WorkOrderListActivity.EXTRA_PROJECT_ID, p.id);
        startActivity(i);
    }

    private void showCreateDialog() {
        EditText input = new EditText(this);
        input.setHint("Nome progetto (es. Lago di Garda 2026)");
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(this)
            .setTitle("Nuovo progetto")
            .setView(input)
            .setPositiveButton("Crea", (d, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) { Toast.makeText(this, "Nome vuoto", Toast.LENGTH_SHORT).show(); return; }
                ProjectStore.createProject(this, projects, name);
                reload();
            })
            .setNegativeButton("Annulla", null)
            .show();
        input.post(() -> { input.requestFocus(); });
    }

    private void confirmDeleteProject(Project p) {
        new MaterialAlertDialogBuilder(this)
            .setTitle("Elimina progetto")
            .setMessage("Eliminare «" + p.name + "»?\nGli ordini di lavoro e i CSV rimangono su disco.")
            .setPositiveButton("Elimina", (d, w) -> {
                ProjectStore.deleteProject(this, projects, p);
                reload();
            })
            .setNegativeButton("Annulla", null)
            .show();
    }

    private void applyInsets(MaterialToolbar toolbar, FloatingActionButton fab) {
        ViewCompat.setOnApplyWindowInsetsListener(toolbar, (v, insets) -> {
            int top = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top;
            v.setPadding(v.getPaddingLeft(), top, v.getPaddingRight(), v.getPaddingBottom());
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            lp.height = dp(56) + top;
            v.setLayoutParams(lp);
            return insets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(fab, (v, insets) -> {
            int bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            lp.bottomMargin = dp(24) + bottom;
            v.setLayoutParams(lp);
            return insets;
        });
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
