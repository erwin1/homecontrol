package homecontrol.impl.volvo;


import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import io.quarkus.oidc.client.OidcClient;
import io.quarkus.oidc.IdToken;
import io.quarkus.oidc.RefreshToken;
import io.quarkus.security.Authenticated;
import org.eclipse.microprofile.jwt.JsonWebToken;

import io.smallrye.mutiny.Uni;

import java.net.URI;

@Path("/")
public class VolvoAuthResource {

    private static final Logger LOG = Logger.getLogger(VolvoAuthResource.class);

    @Inject
    JsonWebToken accessToken;

    @Inject
    RefreshToken refreshToken;

    @Inject
    VolvoTokenService volvoTokenService;

    private static String RT;

    @GET
    @Path("/volvo-setup")
    @Authenticated
    public Response volvoAuthSetup() {
        volvoTokenService.addToken(accessToken.getRawToken(), accessToken.getExpirationTime(), refreshToken.getToken());

        return Response.seeOther(URI.create("/config")).build();
    }



}