package com.example.platform.chat.mapper;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.Function;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/** Persist published codes, not Java enum identifiers. */
public final class ChatCodeTypeHandler<T> extends BaseTypeHandler<T> {
    private final Function<T, String> encode;
    private final Function<String, T> decode;

    public ChatCodeTypeHandler(Function<T, String> encode, Function<String, T> decode) {
        this.encode = encode;
        this.decode = decode;
    }

    @Override
    public void setNonNullParameter(PreparedStatement statement, int i, T value, JdbcType jdbcType)
            throws SQLException {
        statement.setString(i, encode.apply(value));
    }

    @Override
    public T getNullableResult(ResultSet rs, String column) throws SQLException {
        return read(rs.getString(column));
    }

    @Override
    public T getNullableResult(ResultSet rs, int i) throws SQLException {
        return read(rs.getString(i));
    }

    @Override
    public T getNullableResult(CallableStatement statement, int i) throws SQLException {
        return read(statement.getString(i));
    }

    private T read(String value) {
        return value == null ? null : decode.apply(value);
    }
}
