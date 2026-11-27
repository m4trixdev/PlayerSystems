package br.com.m4trixdev;

import br.com.m4trixdev.api.PlayerSystemsApi;
import br.com.m4trixdev.api.economy.EconomyService;
import br.com.m4trixdev.api.profile.ProfileService;
import br.com.m4trixdev.api.rank.RankService;
import br.com.m4trixdev.api.session.SessionService;

/**
 * The instance registered in the services manager. It hands out the services under their API types only.
 */
record PlayerSystemsServices(
        ProfileService profiles,
        EconomyService economy,
        RankService ranks,
        SessionService sessions
) implements PlayerSystemsApi {
}
