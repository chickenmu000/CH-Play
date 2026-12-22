package com.ch.play.raid.mythic;

import com.ch.play.raid.RaidWarn;
import io.lumine.mythic.api.adapters.AbstractEntity;
import io.lumine.mythic.api.adapters.AbstractLocation;
import io.lumine.mythic.api.skills.INoTargetSkill;
import io.lumine.mythic.api.skills.ITargetedEntitySkill;
import io.lumine.mythic.api.skills.ITargetedLocationSkill;
import io.lumine.mythic.api.skills.SkillMetadata;
import io.lumine.mythic.api.skills.SkillResult;
import io.lumine.mythic.bukkit.events.MythicMechanicLoadEvent;
import io.lumine.mythic.core.skills.SkillMechanic;
import io.lumine.mythic.core.utils.annotations.MythicMechanic;

/** MythicMobs 메카닉 raidwarn (장판 예고) — 실제 동작은 RaidWarn */
@MythicMechanic(author = "chickenmu000", name = "raidwarn", aliases = {"warn"}, description = "바닥 장판 예고 후 피해")
public class RaidWarnMechanic extends SkillMechanic implements INoTargetSkill, ITargetedEntitySkill, ITargetedLocationSkill {

    private final RaidWarn.Mech mech;

    public RaidWarnMechanic(MythicMechanicLoadEvent event) {
        super(event.getContainer().getManager(), event.getContainer().getFile());
        this.mech = new RaidWarn.Mech(RaidWarn.plugin(), event.getConfig());
    }

    @Override
    public SkillResult cast(SkillMetadata data) {
        return mech.cast(data);
    }

    @Override
    public SkillResult castAtEntity(SkillMetadata data, AbstractEntity target) {
        return mech.castAtEntity(data, target);
    }

    @Override
    public SkillResult castAtLocation(SkillMetadata data, AbstractLocation target) {
        return mech.castAtLocation(data, target);
    }
}
