package com.example.platform.modules.transactiondemo.mapper;

import com.example.platform.modules.transactiondemo.domain.Order;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

public final class OrderStatusTypeHandler extends BaseTypeHandler<Order.Status> {
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, Order.Status status, JdbcType type)
            throws SQLException {
        statement.setString(index, status.code());
    }

    @Override
    public Order.Status getNullableResult(ResultSet result, String column) throws SQLException {
        return Order.Status.fromCode(result.getString(column));
    }

    @Override
    public Order.Status getNullableResult(ResultSet result, int index) throws SQLException {
        return Order.Status.fromCode(result.getString(index));
    }

    @Override
    public Order.Status getNullableResult(CallableStatement statement, int index) throws SQLException {
        return Order.Status.fromCode(statement.getString(index));
    }
}
