package com.ecut.agentops.mapper;

import com.ecut.agentops.model.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface UserMapper {

    int insert(User user);

    User selectByUsername(@Param("username") String username);

    long count();
}
