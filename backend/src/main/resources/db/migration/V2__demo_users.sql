-- Two demo users (no real login yet). The front end sends X-User-Id: 1 or 2.
-- Same receipt, different categories: the per-user few-shot demo for the video.
INSERT INTO users (email, display_name, password_hash) VALUES
    ('alex@demo.snapsort', 'Alex', 'demo-no-login'),
    ('sam@demo.snapsort',  'Sam',  'demo-no-login');
