package app.services;

import app.dtos.security.AuthenticatedUser;
import app.dtos.security.LoginRequestDTO;
import app.dtos.security.LoginResponseDTO;

public interface ISecurityService
{
    LoginResponseDTO login(LoginRequestDTO dto);

    void logout(AuthenticatedUser authUser);

    AuthenticatedUser verifyAndExtract(String token);
}
