package lab.stock.order;

public enum OrderStatus {
    OPEN, PARTIALLY_FILLED, FILLED, CANCELLED;

    public boolean isActive() {
        return this == OPEN || this == PARTIALLY_FILLED;
    }
}
