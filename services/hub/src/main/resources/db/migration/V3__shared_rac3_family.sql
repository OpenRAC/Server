-- Up Your Arsenal's PAL and NTSC-U players share one family, rac3-60-1, so their stats merge into it.
-- The old families' rows stay for games not updated yet.

-- Totals add up.
INSERT INTO player_stats (account_id, family, games, wins, kills, deaths, score, updated_at)
SELECT account_id, 'rac3-60-1', sum(games), sum(wins), sum(kills), sum(deaths), sum(score), max(updated_at)
FROM player_stats
WHERE family IN ('rac3-pal-1', 'rac3-ntsc-1', 'rac3-60-1')
GROUP BY account_id
ON CONFLICT (account_id, family) DO UPDATE SET games = EXCLUDED.games, wins = EXCLUDED.wins, kills = EXCLUDED.kills,
    deaths = EXCLUDED.deaths, score = EXCLUDED.score, updated_at = EXCLUDED.updated_at;

-- The game's own values cannot be added without reading them, so the newest row counts.
INSERT INTO ladder_stats (account_id, family, ladder_type, stats, updated_at)
SELECT DISTINCT ON (account_id, ladder_type) account_id, 'rac3-60-1', ladder_type, stats, updated_at
FROM ladder_stats
WHERE family IN ('rac3-pal-1', 'rac3-ntsc-1', 'rac3-60-1')
ORDER BY account_id, ladder_type, updated_at DESC, family
ON CONFLICT (account_id, family, ladder_type) DO UPDATE SET stats = EXCLUDED.stats, updated_at = EXCLUDED.updated_at;

INSERT INTO career_stats (account_id, family, stats, updated_at)
SELECT DISTINCT ON (account_id) account_id, 'rac3-60-1', stats, updated_at
FROM career_stats
WHERE family IN ('rac3-pal-1', 'rac3-ntsc-1', 'rac3-60-1')
ORDER BY account_id, updated_at DESC, family
ON CONFLICT (account_id, family) DO UPDATE SET stats = EXCLUDED.stats, updated_at = EXCLUDED.updated_at;
