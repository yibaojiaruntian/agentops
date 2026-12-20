package com.ecut.agentops.mapper;

import com.ecut.agentops.model.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface UserMapper {

    int insert(User user);

    User selectByUsername(@Param("username") String username);

    User selectById(@Param("id") Long id);

    List<User> selectAll();

    int updateEnabled(@Param("id") Long id, @Param("enabled") boolean enabled);

    int updatePasswordHash(@Param("id") Long id, @Param("passwordHash") String passwordHash);

    long count();
}
