package com.junzhou.membership;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Value;

public interface PointsBatchService {
    /** 针对选定会员批量发放积分并记录幂等批次。 */
    BatchResult grant(JsonNode body);

    @Value
    public static class BatchResult {
        String batchNo;
        int memberCount;
        String totalPoints;
    }
}
