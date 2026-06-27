package it.videoispezioni.sonarmitebtx;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import it.videoispezioni.sonarmitebtx.model.Project;
import it.videoispezioni.sonarmitebtx.model.WorkOrder;

public class ProjectStore {

    private static final String FILE_NAME = "projects.json";

    // ---- Lettura/scrittura ------------------------------------------------

    public static List<Project> load(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        List<Project> list = new ArrayList<>();
        if (!f.exists()) return list;
        try {
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new FileReader(f));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            JSONObject root = new JSONObject(sb.toString());
            JSONArray pa = root.optJSONArray("projects");
            if (pa == null) return list;
            for (int i = 0; i < pa.length(); i++) {
                JSONObject pj = pa.getJSONObject(i);
                Project p = new Project(pj.getString("id"), pj.getString("name"), pj.getLong("createdMs"));
                JSONArray oa = pj.optJSONArray("orders");
                if (oa != null) {
                    for (int j = 0; j < oa.length(); j++) {
                        JSONObject oj = oa.getJSONObject(j);
                        p.orders.add(new WorkOrder(oj.getString("id"), oj.getString("name"), oj.getLong("createdMs")));
                    }
                }
                list.add(p);
            }
        } catch (Exception ignored) {}
        return list;
    }

    public static void save(Context ctx, List<Project> projects) {
        try {
            JSONArray pa = new JSONArray();
            for (Project p : projects) {
                JSONObject pj = new JSONObject();
                pj.put("id", p.id);
                pj.put("name", p.name);
                pj.put("createdMs", p.createdMs);
                JSONArray oa = new JSONArray();
                for (WorkOrder wo : p.orders) {
                    JSONObject oj = new JSONObject();
                    oj.put("id", wo.id);
                    oj.put("name", wo.name);
                    oj.put("createdMs", wo.createdMs);
                    oa.put(oj);
                }
                pj.put("orders", oa);
                pa.put(pj);
            }
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("projects", pa);
            FileWriter fw = new FileWriter(new File(ctx.getFilesDir(), FILE_NAME));
            fw.write(root.toString());
            fw.close();
        } catch (Exception ignored) {}
    }

    // ---- Creazione --------------------------------------------------------

    public static Project createProject(Context ctx, List<Project> projects, String name) {
        Project p = new Project("p_" + System.currentTimeMillis(), name, System.currentTimeMillis());
        projects.add(p);
        save(ctx, projects);
        return p;
    }

    public static WorkOrder createWorkOrder(Context ctx, List<Project> projects, Project p, String name) {
        WorkOrder wo = new WorkOrder("ol_" + System.currentTimeMillis(), name, System.currentTimeMillis());
        p.orders.add(wo);
        save(ctx, projects);
        File dir = getWorkOrderDir(ctx, p, wo);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return wo;
    }

    // ---- Eliminazione -----------------------------------------------------

    public static void deleteWorkOrder(Context ctx, List<Project> projects, Project p, WorkOrder wo) {
        p.orders.remove(wo);
        save(ctx, projects);
    }

    public static void deleteProject(Context ctx, List<Project> projects, Project p) {
        projects.remove(p);
        save(ctx, projects);
    }

    // ---- Directory dei dati -----------------------------------------------

    public static File getWorkOrderDir(Context ctx, Project p, WorkOrder wo) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) base = ctx.getFilesDir();
        return new File(base, "progetti" + File.separator + p.id + File.separator + wo.id);
    }

    // ---- Statistiche veloci -----------------------------------------------

    /** Numero di file CSV nella directory dell'ordine di lavoro. */
    public static int csvCount(Context ctx, Project p, WorkOrder wo) {
        File dir = getWorkOrderDir(ctx, p, wo);
        if (!dir.exists()) return 0;
        String[] files = dir.list((d, n) -> n.endsWith(".csv"));
        return files != null ? files.length : 0;
    }

    /** Data ultima sessione (modifica più recente tra i CSV). */
    public static long lastSessionMs(Context ctx, Project p, WorkOrder wo) {
        File dir = getWorkOrderDir(ctx, p, wo);
        if (!dir.exists()) return 0;
        File[] files = dir.listFiles((d, n) -> n.endsWith(".csv"));
        if (files == null || files.length == 0) return 0;
        long latest = 0;
        for (File f : files) if (f.lastModified() > latest) latest = f.lastModified();
        return latest;
    }

    public static String formatDate(long ms) {
        if (ms == 0) return "--";
        return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(new Date(ms));
    }
}
