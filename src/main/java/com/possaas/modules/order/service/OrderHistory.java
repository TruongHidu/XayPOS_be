package com.possaas.modules.order.service;

import com.possaas.modules.order.entity.*;
import com.possaas.modules.order.repository.OrderItemStatusHistoryRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component @RequiredArgsConstructor
public class OrderHistory {
    private final OrderItemStatusHistoryRepository histories;
    public void created(Order order,List<OrderItem> lines,UUID actor,Instant now) { record(order,lines,actor,null,OrderItemStatus.PENDING,null,now); }
    public void cancelled(Order order,List<OrderItem> lines,UUID actor,String reason,Instant now) { record(order,lines,actor,OrderItemStatus.PENDING,OrderItemStatus.CANCELLED,reason,now); }
    public void cancelled(Order order,OrderItem line,OrderItemStatus from,UUID actor,String reason,Instant now) {
        record(order,List.of(line),actor,from,OrderItemStatus.CANCELLED,reason,now);
    }
    public void transitioned(Order order,OrderItem line,UUID actor,OrderItemStatus from,Instant now) {
        record(order,List.of(line),actor,from,line.getStatus(),null,now);
    }
    public void transitioned(Order order,List<OrderItem> lines,UUID actor,OrderItemStatus from,OrderItemStatus to,Instant now) {
        record(order,lines,actor,from,to,null,now);
    }
    private void record(Order order,List<OrderItem> lines,UUID actor,OrderItemStatus from,OrderItemStatus to,String note,Instant now) {
        histories.saveAll(lines.stream().map(line->{
            var entry=new OrderItemStatusHistory(); entry.setRestaurantId(order.getRestaurantId()); entry.setOrderItemId(line.getId());
            entry.setFromStatus(from); entry.setToStatus(to); entry.setChangedBy(actor); entry.setNote(note);
            entry.setChangedAt(now.truncatedTo(ChronoUnit.MICROS)); entry.setChangeSequence(order.getMutationSequence()); return entry;
        }).toList());
    }
}
