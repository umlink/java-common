package com.example.platform.common;

import java.util.List;

public record PageResult<T>(long page, int size, List<T> records, long total) {
    public static void check(long page, int size) {
        if (page < 1 || size < 1 || size > 100 || page - 1 > Long.MAX_VALUE / size) {
            throw new UseCaseException(UseCaseException.Reason.INVALID, "分页参数不正确");
        }
    }
}
