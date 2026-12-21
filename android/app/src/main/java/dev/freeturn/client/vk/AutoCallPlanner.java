package dev.freeturn.client.vk;

/** Сколько звонков нужно под заданное число потоков. */
public final class AutoCallPlanner {
    /** Максимум звонков за одно подключение: больше VK не прощает, а потоков на 8 звонков хватает с запасом. */
    public static final int MAX_CALLS = 8;

    private AutoCallPlanner() {
    }

    /** @param streamsPerCall сколько потоков делят одни TURN-реквизиты звонка (то же, что {@code streamsPerCred} ядра) */
    public static int callsFor(int streams, int streamsPerCall) {
        if (streams < 1 || streamsPerCall < 1) {
            throw new IllegalArgumentException("streams and streamsPerCall must be positive");
        }
        return Math.min(MAX_CALLS, (streams + streamsPerCall - 1) / streamsPerCall);
    }
}
