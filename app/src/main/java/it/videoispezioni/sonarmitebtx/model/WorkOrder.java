package it.videoispezioni.sonarmitebtx.model;

public class WorkOrder {
    public String id;
    public String name;
    public long createdMs;

    public WorkOrder() {}
    public WorkOrder(String id, String name, long createdMs) {
        this.id = id;
        this.name = name;
        this.createdMs = createdMs;
    }
}
