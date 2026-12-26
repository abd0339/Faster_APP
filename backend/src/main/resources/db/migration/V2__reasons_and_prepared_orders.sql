-- Why an admin blocked somebody or refused a driver.
ALTER TABLE users ADD COLUMN block_reason varchar(255);
ALTER TABLE users ADD COLUMN rejection_reason varchar(255);

-- When the store began to prepare the order, and when support was told that
-- no driver comes for it.
ALTER TABLE orders ADD COLUMN store_started_at timestamp(6);
ALTER TABLE orders ADD COLUMN no_driver_alert_at timestamp(6);
UPDATE orders SET store_started_at = updated_at
WHERE status IN ('PREPARING', 'READY_FOR_PICKUP') AND merchant_id IS NOT NULL;

-- Lists that were read row by row.
CREATE INDEX idx_order_customer ON orders (customer_id);
CREATE INDEX idx_msglog_provider_message ON message_logs (provider_message_id);
CREATE INDEX idx_msglog_related_order ON message_logs (related_order_id);
