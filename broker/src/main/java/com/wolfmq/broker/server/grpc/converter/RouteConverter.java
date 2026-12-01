package com.wolfmq.broker.server.grpc.converter;

import apache.rocketmq.v2.AddressScheme;
import apache.rocketmq.v2.Assignment;
import apache.rocketmq.v2.Broker;
import apache.rocketmq.v2.Code;
import apache.rocketmq.v2.Endpoints;
import apache.rocketmq.v2.MessageQueue;
import apache.rocketmq.v2.Permission;
import apache.rocketmq.v2.QueryAssignmentRequest;
import apache.rocketmq.v2.QueryAssignmentResponse;
import apache.rocketmq.v2.QueryRouteRequest;
import apache.rocketmq.v2.QueryRouteResponse;
import apache.rocketmq.v2.Resource;
import apache.rocketmq.v2.Status;
import cn.coderule.common.util.net.Address;
import com.wolfmq.common.foundation.constant.MQConstants;
import com.wolfmq.common.domain.meta.topic.constant.PermName;
import com.wolfmq.common.server.registry.GroupInfo;
import com.wolfmq.common.server.registry.route.QueueInfo;
import com.wolfmq.common.server.registry.route.RouteInfo;
import com.wolfmq.rpc.common.grpc.response.ResponseBuilder;
import com.wolfmq.common.domain.message.enums.MessageType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RouteConverter {
    public static QueryAssignmentResponse toAssignmentResponse(
        RouteInfo routeInfo,
        boolean fifo,
        QueryAssignmentRequest request
    ) {
        if (routeInfo == null) {
            return buildEmptyAssignmentResponse(topicNotFoundStatus(request.getTopic()));
        }

        List<Assignment> assignmentList = getAssignmentList(routeInfo, fifo, request);
        return buildAssignmentResponse(assignmentList);
    }

    public static QueryRouteResponse toRouteResponse(
        RouteInfo routeInfo,
        MessageType messageType,
        QueryRouteRequest request
    ) {
        if (routeInfo == null) {
            return buildEmptyRouteResponse(topicNotFoundStatus(request.getTopic()));
        }

        Map<String, Map<Long, Broker>> brokerMap = buildBrokerMap(routeInfo);
        List<MessageQueue> queueList = generateQueueList(routeInfo, messageType, request, brokerMap);
        return buildRouteResponse(queueList);
    }

    private static String topicNotFoundMessage(Resource topic) {
        return "topic not found: " + topic.getName();
    }

    private static QueryAssignmentResponse buildEmptyAssignmentResponse(Status status) {
        return QueryAssignmentResponse.newBuilder()
            .setStatus(status)
            .build();
    }

    private static Status topicNotFoundStatus(Resource topic) {
        return ResponseBuilder.getInstance().buildStatus(
            Code.TOPIC_NOT_FOUND,
            topicNotFoundMessage(topic)
        );
    }

    private static QueryRouteResponse buildEmptyRouteResponse(Status status) {
        return QueryRouteResponse.newBuilder()
            .setStatus(status)
            .build();
    }

    private static List<Assignment> getAssignmentList(
        RouteInfo routeInfo,
        boolean fifo,
        QueryAssignmentRequest request
    ) {
        Map<String, Map<Long, Broker>> brokerMap = buildBrokerMap(routeInfo);

        List<Assignment> assignments = new ArrayList<>();
        for (QueueInfo queueData : routeInfo.getQueueDatas()) {
            if (!PermName.isReadable(queueData.getPerm())
                || queueData.getReadQueueNums() <= 0) {
                continue;
            }

            Map<Long, Broker> brokerIdMap = brokerMap.get(queueData.getBrokerName());
            if (brokerIdMap == null) {
                continue;
            }

            addAssignments(assignments, request, brokerIdMap, queueData, fifo);
        }

        return assignments;
    }

    private static void addAssignments(
        List<Assignment> assignments,
        QueryAssignmentRequest request,
        Map<Long, Broker> brokerIdMap,
        QueueInfo queueData,
        boolean fifo
    ) {
        Broker broker = brokerIdMap.get(MQConstants.MASTER_ID);
        Permission permission = toPermission(queueData.getPerm());
        if (!fifo) {
            addAssignment(assignments, request, -1, permission, broker);
            return;
        }

        for (int i = 0; i < queueData.getReadQueueNums(); i++) {
            addAssignment(assignments, request, i, permission, broker);
        }
    }

    private static void addAssignment(List<Assignment> assignments, QueryAssignmentRequest request, int id, Permission permission, Broker broker) {
        MessageQueue defaultMessageQueue = MessageQueue.newBuilder()
            .setTopic(request.getTopic())
            .setId(id)
            .setPermission(permission)
            .setBroker(broker)
            .build();

        assignments.add(Assignment.newBuilder()
            .setMessageQueue(defaultMessageQueue)
            .build());
    }

    private static Permission toPermission(int perm) {
        boolean isReadable = PermName.isReadable(perm);
        boolean isWriteable = PermName.isWriteable(perm);
        if (isReadable && isWriteable) {
            return Permission.READ_WRITE;
        }
        if (isReadable) {
            return Permission.READ;
        }
        if (isWriteable) {
            return Permission.WRITE;
        }
        return Permission.NONE;
    }

    private static QueryAssignmentResponse buildAssignmentResponse(List<Assignment> assignmentList) {
        if (assignmentList.isEmpty()) {
            Status forbidden = ResponseBuilder.getInstance()
                .buildStatus(Code.FORBIDDEN, "no readable queue");

            return QueryAssignmentResponse.newBuilder()
                .setStatus(forbidden)
                .build();
        }

        Status ok = ResponseBuilder.getInstance()
            .buildStatus(Code.OK, "ok");

        return QueryAssignmentResponse.newBuilder()
            .addAllAssignments(assignmentList)
            .setStatus(ok)
            .build();
    }

    private static QueryRouteResponse buildRouteResponse(List<MessageQueue> queueList) {
        Status status = ResponseBuilder.getInstance()
            .buildStatus(Code.OK, Code.OK.name());

        return QueryRouteResponse.newBuilder()
            .setStatus(status)
            .addAllMessageQueues(queueList)
            .build();
    }

    // brokerName -> brokerId -> Broker
    private static Map<String, Map<Long, Broker>> buildBrokerMap(RouteInfo routeInfo) {
        Map<String, Map<Long, Broker>> brokerMap = new HashMap<>();
        if (routeInfo == null) {
            return brokerMap;
        }

        for (GroupInfo groupInfo : routeInfo.getBrokerDatas()) {
            Map<Long, Broker> brokerIdMap = getBrokerIdMap(brokerMap, groupInfo.getBrokerName());
            putBrokerIdMap(brokerIdMap, groupInfo);
        }

        return brokerMap;
    }

    private static List<MessageQueue> generateQueueList(
        RouteInfo routeInfo,
        MessageType topicMessageType,
        QueryRouteRequest request,
        Map<String, Map<Long, Broker>> brokerMap
    ) {
        List<MessageQueue> messageQueueList = new ArrayList<>();
        for (QueueInfo queueData : routeInfo.getQueueDatas()) {
            parseQueueData(queueData, topicMessageType, request, brokerMap, messageQueueList);
        }

        return messageQueueList;
    }

    private static void parseQueueData(
        QueueInfo queueData,
        MessageType topicMessageType,
        QueryRouteRequest request,
        Map<String, Map<Long, Broker>> brokerMap,
        List<MessageQueue> queueList
    ) {
        String brokerName = queueData.getBrokerName();
        Map<Long, Broker> brokerIdMap = brokerMap.get(brokerName);
        if (brokerIdMap == null) {
            return;
        }

        for (Broker broker : brokerIdMap.values()) {
            queueList.addAll(generateQueue(queueData, request.getTopic(), topicMessageType, broker));
        }
    }

    private static List<MessageQueue> generateQueue(
        QueueInfo queueData,
        Resource topic,
        MessageType messageType,
        Broker broker
    ) {
        List<MessageQueue> messageQueueList = new ArrayList<>();

        int r = 0;
        int w = 0;
        int rw = 0;
        if (PermName.isWriteable(queueData.getPerm()) && PermName.isReadable(queueData.getPerm())) {
            rw = Math.min(queueData.getWriteQueueNums(), queueData.getReadQueueNums());
            r = queueData.getReadQueueNums() - rw;
            w = queueData.getWriteQueueNums() - rw;
        } else if (PermName.isWriteable(queueData.getPerm())) {
            w = queueData.getWriteQueueNums();
        } else if (PermName.isReadable(queueData.getPerm())) {
            r = queueData.getReadQueueNums();
        }

        // r here means readOnly queue nums, w means writeOnly queue nums, while rw means both readable and writable queue nums.
        addReadOnlyQueue(messageQueueList, topic, messageType, broker, r);
        addWriteOnlyQueue(messageQueueList, topic, messageType, broker, w);
        addReadWriteQueue(messageQueueList, topic, messageType, broker, rw);

        return messageQueueList;
    }

    private static void addReadOnlyQueue(
        List<MessageQueue> messageQueueList,
        Resource topic,
        MessageType messageType,
        Broker broker,
        int num
    ) {
        int counter = 0;
        for (int i = 0; i < num; i++) {
            MessageQueue messageQueue = MessageQueue.newBuilder()
                .setBroker(broker)
                .setTopic(topic)
                .setId(counter++)
                .setPermission(Permission.READ)
                .addAllAcceptMessageTypes(toTypeList(messageType))
                .build();
            messageQueueList.add(messageQueue);
        }

    }

    private static void addWriteOnlyQueue(
        List<MessageQueue> messageQueueList,
        Resource topic,
        MessageType messageType,
        Broker broker,
        int num
    ) {
        int counter = 0;
        for (int i = 0; i < num; i++) {
            MessageQueue messageQueue = MessageQueue.newBuilder().setBroker(broker).setTopic(topic)
                .setId(counter++)
                .setPermission(Permission.WRITE)
                .addAllAcceptMessageTypes(toTypeList(messageType))
                .build();
            messageQueueList.add(messageQueue);
        }
    }

    private static void addReadWriteQueue(
        List<MessageQueue> messageQueueList,
        Resource topic,
        MessageType messageType,
        Broker broker,
        int num
    ) {
        int counter = 0;
        for (int i = 0; i < num; i++) {
            MessageQueue messageQueue = MessageQueue.newBuilder().setBroker(broker).setTopic(topic)
                .setId(counter++)
                .setPermission(Permission.READ_WRITE)
                .addAllAcceptMessageTypes(toTypeList(messageType))
                .build();
            messageQueueList.add(messageQueue);
        }
    }

    public static List<apache.rocketmq.v2.MessageType> toTypeList(MessageType type) {
        return switch (type) {
            case NORMAL -> Collections.singletonList(apache.rocketmq.v2.MessageType.NORMAL);
            case FIFO -> Collections.singletonList(apache.rocketmq.v2.MessageType.FIFO);
            case TRANSACTION -> Collections.singletonList(apache.rocketmq.v2.MessageType.TRANSACTION);
            case DELAY -> Collections.singletonList(apache.rocketmq.v2.MessageType.DELAY);
            case MIXED -> Arrays.asList(
                apache.rocketmq.v2.MessageType.NORMAL,
                apache.rocketmq.v2.MessageType.FIFO,
                apache.rocketmq.v2.MessageType.DELAY,
                apache.rocketmq.v2.MessageType.TRANSACTION
            );
            default -> Collections.singletonList(apache.rocketmq.v2.MessageType.MESSAGE_TYPE_UNSPECIFIED);
        };
    }

    private static Map<Long, Broker> getBrokerIdMap(Map<String, Map<Long, Broker>> brokerMap, String groupName) {
        Map<Long, Broker> brokerIdMap;
        if (!brokerMap.containsKey(groupName)) {
            brokerIdMap = new HashMap<>();
            brokerMap.put(groupName, brokerIdMap);
        } else {
            brokerIdMap = brokerMap.get(groupName);
        }

        return brokerIdMap;
    }

    private static void putBrokerIdMap(Map<Long, Broker> brokerIdMap, GroupInfo groupInfo) {
        for (Map.Entry<Long, String> entry : groupInfo.getBrokerAddrs().entrySet()) {
            Broker broker = toBroker(entry, groupInfo.getBrokerName());
            brokerIdMap.put(entry.getKey(), broker);
        }
    }

    /**
     * @TODO use address list from registry
     *
     * @param entry GroupInfo.brokerAddrs.entry
     * @param groupName groupName
     * @return Broker
     */
    private static Broker toBroker(Map.Entry<Long, String> entry, String groupName) {
        String addrStr = entry.getValue();
        String[] addrArr = addrStr.split(";");
        List<Address> addrList = new ArrayList<>();
        for (String addr : addrArr) {
            Address address = Address.of(addr);
            addrList.add(address);
        }

        Endpoints endpoints = Endpoints.newBuilder()
            .setScheme(AddressScheme.IPv4)
            .addAllAddresses(toAddress(addrList))
            .build();

        return Broker.newBuilder()
            .setId(Math.toIntExact(entry.getKey()))
            .setName(groupName)
            .setEndpoints(endpoints)
            .build();
    }

    private static List<apache.rocketmq.v2.Address> toAddress(List<Address> addressList) {
        List<apache.rocketmq.v2.Address> result = new ArrayList<>();
        for (Address address : addressList) {
            result.add(toAddress(address));
        }

        return result;
    }

    private static apache.rocketmq.v2.Address toAddress(Address address) {
        return apache.rocketmq.v2.Address.newBuilder()
            .setHost(address.getHost())
            .setPort(address.getPort())
            .build();
    }
}
