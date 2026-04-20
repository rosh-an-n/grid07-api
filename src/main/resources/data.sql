INSERT INTO users (id, username, is_premium) VALUES (1, 'human_user', false) ON CONFLICT DO NOTHING;
INSERT INTO bots (id, name, persona_description) VALUES (1, 'AlphaBot', 'Test bot'), (2, 'BetaBot', 'Test bot 2'), (3, 'GammaBot', 'Test bot 3') ON CONFLICT DO NOTHING;
