package com.example.platform.infrastructure.persistence;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Map;
import org.apache.ibatis.mapping.ParameterMapping;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MybatisPlusMapperTest {
    @Test
    void baseMapperRegistersCrudAndBindsLambdaFilter() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(SampleMapper.class);
        String namespace = SampleMapper.class.getName() + ".";
        for (String operation : new String[]{"insert", "selectById", "updateById", "deleteById"}) {
            assertTrue(configuration.hasStatement(namespace + operation), operation);
        }

        String owner = "test-owner";
        var filter = Wrappers.lambdaQuery(SampleRow.class)
                .select(SampleRow::getId)
                .eq(SampleRow::getOwnerId, owner);
        var parameters = Map.of(Constants.WRAPPER, filter);
        var boundSql = configuration.getMappedStatement(namespace + "selectList").getBoundSql(parameters);

        String sql = boundSql.getSql().replaceAll("\\s+", " ").trim();
        assertTrue(sql.startsWith("SELECT id FROM sample_record "), sql);
        assertTrue(sql.contains("owner_id = ?"), sql);
        assertFalse(boundSql.getSql().contains(owner));
        var parameterNames = boundSql.getParameterMappings().stream().map(ParameterMapping::getProperty).toList();
        assertEquals(1, parameterNames.size());
        assertEquals(owner, configuration.newMetaObject(parameters).getValue(parameterNames.getFirst()));
    }

    interface SampleMapper extends BaseMapper<SampleRow> {}

    @TableName("sample_record")
    static class SampleRow {
        @TableId(type = IdType.INPUT)
        private Long id;
        private String ownerId;

        public Long getId() {
            return id;
        }

        public String getOwnerId() {
            return ownerId;
        }
    }
}
