package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Organization;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface OrganizationMapper {

    int insert(Organization org);

    Organization selectById(@Param("id") Long id);

    Organization selectBySlug(@Param("slug") String slug);

    List<Organization> selectAll();

    int updateName(@Param("id") Long id, @Param("name") String name);

    int updateOwner(@Param("id") Long id, @Param("ownerUserId") Long ownerUserId);

    long count();
}
