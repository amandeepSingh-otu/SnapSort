-- Give every category a color (older rows and API clients that didn't send one), using the same fixed
-- 8-color order as the front end: each user's categories get slots 1, 2, 3... by creation order.
WITH palette(slot, hex) AS (
    VALUES (0, '#2a78d6'), (1, '#eb6834'), (2, '#1baf7a'), (3, '#eda100'),
           (4, '#e87ba4'), (5, '#008300'), (6, '#6250d6'), (7, '#e34948')
), numbered AS (
    SELECT id, (row_number() OVER (PARTITION BY user_id ORDER BY id) - 1) % 8 AS slot
    FROM categories
)
UPDATE categories c SET color = p.hex
FROM numbered n JOIN palette p ON p.slot = n.slot
WHERE c.id = n.id AND c.color IS NULL;

-- Corrections are looked up by item when an item is re-categorized
CREATE INDEX IF NOT EXISTS category_examples_item_idx ON category_examples (item_id);
