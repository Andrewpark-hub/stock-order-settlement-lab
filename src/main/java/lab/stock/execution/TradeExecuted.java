package lab.stock.execution;

// 체결이 생겼다는 스프링 이벤트. 커밋이 끝난 뒤에 Redis·Kafka 로 내보낸다.
public record TradeExecuted(Long executionId, String symbol, long price) {
}
