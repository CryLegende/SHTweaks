package org.Cry_Legende.sHTweaks.modules;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EssentialsZonesTest {

    private static EssentialsZones.Zone zone(String region, float walk, Map<String, Integer> effects) {
        return new EssentialsZones.Zone("spawn", region, walk, effects, List.of(), List.of(), false, false);
    }

    @Test
    void laRegionLaPlusPrioritaireDonneLaVitesse() {
        var wanted = EssentialsZones.merge(List.of(zone("1vs1", 0.2F, Map.of()), zone("spawn", 0.3F, Map.of())));
        assertEquals(0.2F, wanted.walk());
    }

    @Test
    void uneRegionSansVitesseLaisseCelleDuDessous() {
        var wanted = EssentialsZones.merge(List.of(zone("a", Float.NaN, Map.of()), zone("spawn", 0.3F, Map.of())));
        assertEquals(0.3F, wanted.walk());
    }

    @Test
    void lesEffetsDeToutesLesRegionsSAdditionnentLaPlusPrioritaireGagneParEffet() {
        var wanted = EssentialsZones.merge(List.of(
                zone("a", Float.NaN, Map.of("invisibility", 2)),
                zone("b", Float.NaN, Map.of("invisibility", 1, "night_vision", 1))));
        assertEquals(Map.of("invisibility", 2, "night_vision", 1), wanted.effects());
    }

    @Test
    void sansReglageRienNEstVoulu() {
        assertSame(EssentialsZones.Wanted.NONE, EssentialsZones.merge(List.of(zone("a", Float.NaN, Map.of()))));
        assertTrue(Float.isNaN(EssentialsZones.Wanted.NONE.walk()));
    }
}
