package com.example.assignment.mapper;

import com.example.assignment.entity.Ticket;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface TicketMapper {
    int insert(Ticket ticket);
    Ticket selectById(@Param("id") Long id);
    List<Ticket> selectAll();
    int update(Ticket ticket);
}
