package dev.freeturn.client.vk;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.util.Map;

/** Минимальный HTTP-транспорт (POST application/x-www-form-urlencoded), подменяемый в тестах. */
public interface HttpPoster {
    /** @return тело ответа независимо от кода статуса (ошибки VK приходят в JSON) */
    @NonNull
    String post(@NonNull String url, @NonNull Map<String, String> headers, @NonNull String body) throws IOException;
}
