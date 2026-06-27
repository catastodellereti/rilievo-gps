package it.videoispezioni.sonarmitebtx;

import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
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

import java.io.File;
import java.util.List;

import it.videoispezioni.sonarmitebtx.model.Project;
import it.videoispezioni.sonarmitebtx.model.WorkOrder;

public class WorkOrderListActivity extends AppCompatActivity {

    public static final String EXTRA_PROJECT_ID = "project_id";

    private List<Project> projects;
    private Project project;
    private LinearLayout orderList;
    private TextView emptyHint;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_work_order_list);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        orderList = findViewById(R.id.orderList);
        emptyHint  = findViewById(R.id.emptyHint);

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
        String projectId = getIntent().getStringExtra(EXTRA_PROJECT_ID);
        projects = ProjectStore.load(this);
        project = null;
        for (Project p : projects) {
            if (p.id.equals(projectId)) { project = p; break; }
        }
        if (project == null) { finish(); return; }

        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setTitle(project.name);
        tb.setSubtitle("Ordini di lavoro");
        buildList();
    }

    private void buildList() {
        orderList.removeAllViews();
        if (project.orders.isEmpty()) {
            emptyHint.setVisibility(View.VISIBLE);
            return;
        }
        emptyHint.setVisibility(View.GONE);
        for (WorkOrder wo : project.orders) orderList.addView(buildCard(wo));
    }

    private MaterialCardView buildCard(WorkOrder wo) {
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

        // Colonna testo
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvName = new TextView(this);
        tvName.setText(wo.name);
        tvName.setTextColor(ContextCompat.getColor(this, R.color.text));
        tvName.setTextSize(15f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setMaxLines(1);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(tvName);

        int csvCount = ProjectStore.csvCount(this, project, wo);
        long lastMs  = ProjectStore.lastSessionMs(this, project, wo);
        String infoLine = ProjectStore.formatDate(wo.createdMs)
                + (csvCount > 0 ? "  ·  " + csvCount + " CSV" : "");
        TextView tvInfo = new TextView(this);
        tvInfo.setText(infoLine);
        tvInfo.setTextColor(csvCount > 0
                ? ContextCompat.getColor(this, R.color.accent)
                : ContextCompat.getColor(this, R.color.muted));
        tvInfo.setTextSize(11f);
        tvInfo.setPadding(0, dp(2), 0, 0);
        col.addView(tvInfo);

        if (csvCount > 0) {
            TextView tvLast = new TextView(this);
            tvLast.setText("Ultima: " + ProjectStore.formatDate(lastMs));
            tvLast.setTextColor(ContextCompat.getColor(this, R.color.muted));
            tvLast.setTextSize(11f);
            tvLast.setPadding(0, dp(1), 0, 0);
            col.addView(tvLast);
        }

        row.addView(col);
        row.addView(makeIconBtn(R.drawable.ic_delete, R.color.bad,    "Elimina",        () -> confirmDelete(wo)));
        row.addView(makeIconBtn(R.drawable.ic_open,   R.color.accent, "Avvia sessione", () -> openWorkOrder(wo)));

        card.addView(row);
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openWorkOrder(wo));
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

    private void openWorkOrder(WorkOrder wo) {
        File dir = ProjectStore.getWorkOrderDir(this, project, wo);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra(MainActivity.EXTRA_WORK_DIR,      dir.getAbsolutePath());
        i.putExtra(MainActivity.EXTRA_WORK_LABEL,    project.name + " — " + wo.name);
        i.putExtra(MainActivity.EXTRA_PROJECT_NAME,  project.name);
        i.putExtra(MainActivity.EXTRA_ORDER_NAME,    wo.name);
        startActivity(i);
    }

    private void showCreateDialog() {
        EditText input = new EditText(this);
        input.setHint("Nome ordine (es. OL-001 Zona Nord)");
        input.setPadding(dp(16), dp(8), dp(16), dp(8));
        new MaterialAlertDialogBuilder(this)
            .setTitle("Nuovo ordine di lavoro")
            .setView(input)
            .setPositiveButton("Crea", (d, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) { Toast.makeText(this, "Nome vuoto", Toast.LENGTH_SHORT).show(); return; }
                ProjectStore.createWorkOrder(this, projects, project, name);
                reload();
            })
            .setNegativeButton("Annulla", null)
            .show();
        input.post(() -> input.requestFocus());
    }

    private void confirmDelete(WorkOrder wo) {
        new MaterialAlertDialogBuilder(this)
            .setTitle("Elimina ordine")
            .setMessage("Eliminare «" + wo.name + "»?\nI file CSV rimangono su disco.")
            .setPositiveButton("Elimina", (d, w) -> {
                ProjectStore.deleteWorkOrder(this, projects, project, wo);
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
