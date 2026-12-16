package lab.stock.execution;

// 체결이 생겼다는 스프링 이벤트. 커밋이 끝난 뒤에 아웃박스 행을 읽어 Redis·Kafka 로 내보낸다.
public record TradeExecuted(Long outboxId, Long executionId, String symbol, long price) {
}
