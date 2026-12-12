package com.example.platform.user.mapper;

import com.example.platform.user.domain.H5User;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface H5UserMapper {
    @Select("SELECT id, username, password_hash AS passwordHash, enabled FROM h5_user WHERE username=#{key}")
    H5User byUsername(@Param("key") String username);

    @Select("SELECT id, username, password_hash AS passwordHash, enabled FROM h5_user WHERE id=#{id}")
    H5User byId(@Param("id") String id);

    @Insert("INSERT INTO h5_user(id, username, password_hash) VALUES (#{id}, #{username}, #{passwordHash})")
    void insert(H5User user);
}
