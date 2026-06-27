package it.videoispezioni.sonarmitebtx.model;

import java.util.ArrayList;
import java.util.List;

public class Project {
    public String id;
    public String name;
    public long createdMs;
    public final List<WorkOrder> orders = new ArrayList<>();

    public Project() {}
    public Project(String id, String name, long createdMs) {
        this.id = id;
        this.name = name;
        this.createdMs = createdMs;
    }
}
