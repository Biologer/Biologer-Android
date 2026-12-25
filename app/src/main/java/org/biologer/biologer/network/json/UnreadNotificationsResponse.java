package org.biologer.biologer.network.json;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({
        "data",
        "links",
        "meta",
        "max_updated_at"
})

public class UnreadNotificationsResponse {
    @JsonProperty("data")
    private List<UnreadNotification> data;
    @JsonProperty("meta")
    private UnreadNotificationMeta meta;
    @JsonProperty("max_updated_at")
    private Long maxUpdatedAt;
    @JsonIgnore
    private Map<String, Object> additionalProperties = new HashMap<>();
    @JsonProperty("data")
    public List<UnreadNotification> getData() {
        return data;
    }

    public UnreadNotificationMeta getMeta() {
        return meta;
    }

    public Long getMaxUpdatedAt() {
        return maxUpdatedAt;
    }
}
