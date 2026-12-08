package com.pes2017.recomp

/**
 * The shell's one-time migration (P6-T01): new state seeded from old state,
 * without ever writing over a choice the player already made.
 *
 * The rules are deliberately narrow:
 *
 *   * it runs once — [Prefs.shellVersion] records that it did, and a second run
 *     (`shellVersion == VERSION`) plans nothing;
 *   * it **seeds** the shell's HUD copy from `showStats`/`hudLevel` only when
 *     that copy has never been written; an existing value means the player has
 *     already used the HUD page and it is left alone;
 *   * it pins a profile only when the player has neither chosen one nor
 *     overridden a field, and only when a profile actually matched — so an
 *     automatic phone stays automatic, and a choice made after the migration is
 *     never re-seeded;
 *   * it never touches an old key. [Prefs.hudLevel], `showStats`, the layout
 *     files and every `Prefs` key that existed before this class are read only.
 *
 * Pure so [ShellMigrationTest] can prove the idempotence on the host.
 */
object ShellMigration {

    /** Bumped when a later phase has new state to seed. */
    const val VERSION = 1

    /**
     * What the migration would do, given what is stored. `null` fields are
     * writes the migration declines to make.
     */
    data class Plan(
        val version: Int,
        val hudVisible: Boolean?,
        val hudLevel: Int?,
        val profileId: String?,
    ) {
        val writes: Boolean
            get() = hudVisible != null || hudLevel != null || profileId != null
    }

    /**
     * [shellVersion] is what is stored (0 on anything older than this build).
     * [hudSeeded] says whether the shell has ever written its own HUD copy;
     * [profileId] and [overrides] are the two shell keys P3-T05 already reads.
     */
    fun plan(
        shellVersion: Int,
        hudSeeded: Boolean,
        storedHudLevel: Int,
        profileId: String,
        overrides: String,
        matchedProfileId: String?,
    ): Plan {
        if (shellVersion >= VERSION) return Plan(VERSION, null, null, null)
        val seedHud = !hudSeeded
        val automatic = profileId.isEmpty() && overrides.isEmpty()
        return Plan(
            version = VERSION,
            hudVisible = if (seedHud) storedHudLevel != Prefs.HUD_OFF else null,
            hudLevel = if (seedHud) storedHudLevel else null,
            profileId = if (automatic && matchedProfileId != null) matchedProfileId else null,
        )
    }

    /** Runs the plan for [prefs]; returns true when this call migrated. */
    fun run(prefs: Prefs, matchedProfileId: String?): Boolean {
        val migrated = prefs.shellVersion < VERSION
        val plan = plan(
            shellVersion = prefs.shellVersion,
            hudSeeded = prefs.shellHudSeeded,
            storedHudLevel = prefs.hudLevel,
            profileId = prefs.shellProfileId,
            overrides = prefs.shellProfileOverrides,
            matchedProfileId = matchedProfileId,
        )
        if (plan.hudVisible != null) prefs.shellHudVisible = plan.hudVisible
        if (plan.hudLevel != null) prefs.shellHudLevel = plan.hudLevel
        plan.profileId?.let { prefs.shellProfileId = it }
        prefs.shellVersion = plan.version
        return migrated
    }
}
