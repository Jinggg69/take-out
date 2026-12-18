-- Keep equivalent visible indexes (including composite indexes beginning with order_id).
DELIMITER $$
DROP PROCEDURE IF EXISTS _junzhou_order_detail_lookup$$
CREATE PROCEDURE _junzhou_order_detail_lookup()
BEGIN
  IF DATABASE() IS NULL OR DATABASE() IN ('mysql','sys','information_schema','performance_schema')
      OR NOT EXISTS (SELECT 1 FROM information_schema.columns
                     WHERE table_schema=DATABASE() AND table_name='order_detail'
                       AND column_name='order_id' AND data_type='bigint' AND is_nullable='NO') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected order_detail.order_id in the application database';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.statistics
                 WHERE table_schema=DATABASE() AND table_name='order_detail'
                   AND seq_in_index=1 AND column_name='order_id' AND is_visible='YES'
                   AND index_type='BTREE') THEN
    ALTER TABLE order_detail ADD INDEX idx_order_detail_order(order_id);
  END IF;
END$$
CALL _junzhou_order_detail_lookup()$$
DROP PROCEDURE _junzhou_order_detail_lookup$$
DELIMITER ;
