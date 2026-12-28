package com.faster.backend.service;

import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.faster.backend.entity.Order;

/**
 * The WhatsApp messages Meta approved. A free text cannot be sent to someone
 * who never wrote to us, so each message is a template with numbered values.
 * A template with no id configured is off: the SMS is sent.
 */
@Component
public class WhatsAppTemplates {

    /** One approved template with the values for {{1}}, {{2}}, ... */
    public record Message(String contentSid, Map<String, String> variables) {
    }

    private final TrackingLinks trackingLinks;
    private final String orderPlacedSid;
    private final String driverOnWaySid;

    public WhatsAppTemplates(TrackingLinks trackingLinks,
            @Value("${twilio.whatsapp.order-placed-sid:}") String orderPlacedSid,
            @Value("${twilio.whatsapp.driver-on-way-sid:}") String driverOnWaySid) {
        this.trackingLinks = trackingLinks;
        this.orderPlacedSid = orderPlacedSid.trim();
        this.driverOnWaySid = driverOnWaySid.trim();
    }

    /**
     * "Your order from {{1}} was placed. Order number: {{2}}. Total to pay:
     * {{3}} USD in cash." The button opens /tracking/public/{{4}}. Only for a
     * store's order: a parcel or a ride is not "from" anyone. Null = use SMS.
     */
    public Message orderPlaced(Order order) {
        if (orderPlacedSid.isEmpty() || order.getMerchant() == null || order.getGrandTotal() == null) {
            return null;
        }
        return new Message(orderPlacedSid, variables(
                value(order.getMerchant().getFullName(), 60, "the store"),
                order.getTrackingCode(),
                order.getGrandTotal().setScale(2, RoundingMode.HALF_UP).toPlainString(),
                trackingLinks.pathEndFor(order.getTrackingCode())));
    }

    /**
     * "Your driver {{1}} is on the way with order {{2}}. Vehicle: {{3}}, plate
     * {{4}}." The button opens /tracking/public/{{5}}. For store orders and
     * parcels, not for rides. Null = use SMS.
     */
    public Message driverOnWay(Order order) {
        if (driverOnWaySid.isEmpty() || order.getOrderType() != Order.OrderType.LOGISTICS
                || order.getDriver() == null) {
            return null;
        }
        return new Message(driverOnWaySid, variables(
                value(order.getDriver().getFullName(), 60, "from Faster"),
                order.getTrackingCode(),
                value(order.getDriver().getVehicleType(), 20, "not given"),
                value(order.getDriver().getVehiclePlate(), 20, "not given"),
                trackingLinks.pathEndFor(order.getTrackingCode())));
    }

    private static Map<String, String> variables(String... values) {
        Map<String, String> variables = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i++) {
            variables.put(String.valueOf(i + 1), values[i]);
        }
        return variables;
    }

    // WhatsApp refuses an empty value, a line break and long runs of spaces.
    private static String value(String text, int max, String fallback) {
        String clean = text == null ? "" : text.replaceAll("[\\s\\p{Z}\\p{Cc}]+", " ").trim();
        if (clean.codePointCount(0, clean.length()) > max) {
            clean = clean.substring(0, clean.offsetByCodePoints(0, max)).trim();
        }
        return clean.isEmpty() ? fallback : clean;
    }
}
