-- Stop catalog writers first. Each table switches both indexes in a single ALTER.
DELIMITER $$
DROP PROCEDURE IF EXISTS _junzhou_catalog_names$$
CREATE PROCEDURE _junzhou_catalog_names()
BEGIN
  IF DATABASE() IS NULL OR DATABASE() IN ('mysql','sys','information_schema','performance_schema') THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Select the application database';
  END IF;

  -- Validate all three tables before the first implicit DDL commit.
  IF (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema=DATABASE() AND table_name IN ('category','dish','setmeal')
        AND column_name IN ('tenant_id','name') AND is_nullable='NO') <> 6 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected explicit catalog ownership and names';
  END IF;
  IF (SELECT COUNT(*) FROM (
      SELECT table_name FROM information_schema.statistics
      WHERE table_schema=DATABASE() AND table_name IN ('category','dish','setmeal')
        AND index_name=CONCAT('idx_',table_name,'_name')
      GROUP BY table_name
      HAVING MAX(non_unique)=0 AND COUNT(sub_part)=0 AND COUNT(*)=COUNT(column_name)
         AND GROUP_CONCAT(column_name ORDER BY seq_in_index) IN ('name','tenant_id,name')
  ) AS known_indexes) <> 3 OR EXISTS (
      SELECT 1 FROM information_schema.statistics
      WHERE table_schema=DATABASE() AND table_name IN ('category','dish','setmeal')
        AND non_unique=0 AND index_name<>CONCAT('idx_',table_name,'_name')
      GROUP BY table_name,index_name
      HAVING COUNT(*)=1 AND MAX(column_name)='name'
  ) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected catalog name indexes, inspect before migrating';
  END IF;

  IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
             AND table_name='category' AND index_name='idx_category_name' AND seq_in_index=1 AND column_name='name') THEN
    ALTER TABLE category DROP INDEX idx_category_name, ADD UNIQUE KEY idx_category_name(tenant_id,name);
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
             AND table_name='dish' AND index_name='idx_dish_name' AND seq_in_index=1 AND column_name='name') THEN
    ALTER TABLE dish DROP INDEX idx_dish_name, ADD UNIQUE KEY idx_dish_name(tenant_id,name);
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
             AND table_name='setmeal' AND index_name='idx_setmeal_name' AND seq_in_index=1 AND column_name='name') THEN
    ALTER TABLE setmeal DROP INDEX idx_setmeal_name, ADD UNIQUE KEY idx_setmeal_name(tenant_id,name);
  END IF;
END$$
CALL _junzhou_catalog_names()$$
DROP PROCEDURE _junzhou_catalog_names$$
DELIMITER ;
