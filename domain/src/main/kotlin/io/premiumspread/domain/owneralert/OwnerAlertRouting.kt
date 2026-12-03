package io.premiumspread.domain.owneralert

/** owner 알림 outbox 행의 채널. DB `account_pnl_mail.channel` 값 = enum 이름. */
enum class OwnerAlertChannel { EMAIL, DISCORD }

/** Discord webhook(채널) 논리 대상. DB `discord_target` 값 = enum 이름. URL 은 adapter 설정이 소유한다. */
enum class DiscordTarget { PNL, MARKET, OPS }

/** Discord 푸시 수준. SILENT = flags 4096, SOUND = 기본, HERE = 기본 + content "@here". DB `discord_push` 값 = enum 이름. */
enum class DiscordPush { SILENT, SOUND, HERE }

data class DiscordRoute(val target: DiscordTarget, val push: DiscordPush)

data class OwnerAlertRoute(val email: Boolean, val discord: DiscordRoute?)

/**
 * owner 알림 종류와 기본 경로 — 라우팅 표의 유일한 코드 위치(design §3.2).
 * 이 enum 전체에 대한 `when` 을 코드 어디에도 두지 않는다 (#89~#91 이 값을 더한다).
 */
enum class OwnerAlertKind(val defaultRoute: OwnerAlertRoute) {
    PROFIT(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    HOURLY_REPORT(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    MONITORING_OUTAGE(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))),
    MONITORING_RECOVERED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))),
    POSITION_CHANGED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    NET_PERCENT_SWING(OwnerAlertRoute(email = false, discord = null)),
    UNRECOVERED_REMINDER(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    REFERENCE_STEP(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    LIQUIDATION_PROXIMITY(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.HERE))),
    LIQUIDATION_EASED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    FX_INGESTION_DELAYED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))),
    MARKET_STREAM_DOWN(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))),
    JOB_CONSECUTIVE_FAILURES(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))),
    OPS_RECOVERED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SILENT))),
    PREMIUM_SWING(OwnerAlertRoute(email = false, discord = null)),
    PREMIUM_THRESHOLD_CROSSED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.SOUND))),
    PREMIUM_NEW_EXTREME(OwnerAlertRoute(email = false, discord = null)),
    DAILY_SUMMARY(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT))),
    BOX_UNAVAILABLE(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))),
    HEDGE_BROKEN(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.HERE))),
    BOX_TIMEOUT(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SOUND))),
    BOX_ENTRY(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.HERE))),
    BOX_EXIT(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.HERE))),
    BOX_APPROACH(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT))),
    PREMIUM_BOX_EXTREME(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT))),
    BOX_HOURLY(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT))),
    REALIZED_PNL_SETTLED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT))),
    ;

    /** 설정 key — `HOURLY_REPORT` → `hourly-report`. */
    val key: String get() = name.lowercase().replace('_', '-')

    companion object {
        /** trim·소문자화한 [key] 와 같은 종류. 없으면 null. */
        fun fromKey(key: String): OwnerAlertKind? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

/** env 로 받은 종류별 덮어쓰기. null/false 는 "지정 안 함". */
data class OwnerAlertRouteOverride(
    val email: Boolean? = null,
    val discordTarget: DiscordTarget? = null,
    val discordDisabled: Boolean = false,
    val push: DiscordPush? = null,
) {
    init {
        require(!(discordDisabled && discordTarget != null)) { "discordTarget must not be set when discord is disabled." }
    }
}

/** 이번 기동에서 실제로 쓸 수 있는 채널 (sender bean 존재). */
data class OwnerAlertChannels(val email: Boolean, val discord: Boolean)

class OwnerAlertRouting(
    val channels: OwnerAlertChannels,
    private val overrides: Map<OwnerAlertKind, OwnerAlertRouteOverride> = emptyMap(),
) {
    /** 기본 경로 ⊕ override ⊕ 채널 가용성 (design §3.3 규칙 전문). */
    fun resolve(kind: OwnerAlertKind): OwnerAlertRoute {
        val default = kind.defaultRoute
        val override = overrides[kind] ?: OwnerAlertRouteOverride()

        val configuredDiscord = when {
            override.discordDisabled -> null

            else -> default.discord?.let { DiscordRoute(override.discordTarget ?: it.target, override.push ?: it.push) }
                ?: override.discordTarget?.let { DiscordRoute(it, override.push ?: DiscordPush.SOUND) }
        }
        val discord = if (channels.discord) configuredDiscord else null
        // 메일은 override 가 email=true 로 명시한 종류만 간다. Discord 가 없어도 메일로 대체하지 않는다 (#157 D1).
        val email = channels.email && (override.email ?: default.email)
        return OwnerAlertRoute(email, discord)
    }

    override fun toString(): String = "OwnerAlertRouting(channels=$channels, overrides=$overrides)"

    companion object {
        /** 메일만, 모든 종류 email=true 명시 — 테스트·Job 생성자 기본값용. 운영 wiring 은 쓰지 않는다. */
        val EMAIL_ONLY: OwnerAlertRouting = OwnerAlertRouting(
            OwnerAlertChannels(email = true, discord = false),
            OwnerAlertKind.entries.associateWith { OwnerAlertRouteOverride(email = true) },
        )
    }
}
