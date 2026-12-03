package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** El mínimo de caracteres de la búsqueda de jugadores. Los filtros y el orden están en la de integración. */
@ExtendWith(MockitoExtension.class)
class UsuarioBusquedaServiceTest {

    @Mock private UsuarioRepository usuarioRepository;

    @InjectMocks
    private UsuarioBusquedaService usuarioBusquedaService;

    @ParameterizedTest(name = "q = \"{0}\"")
    @NullSource
    @ValueSource(strings = {"  a ", "ab", "    "})
    void elMinimoDeTresCaracteresNoCuentaLosEspacios(String q) {
        assertThatThrownBy(() -> usuarioBusquedaService.buscarJugadores(q, 0, 20))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.VALIDACION);
                    assertThat(e.getPropiedades()).containsEntry("errores", List.of(new ErrorCampo("q",
                            ErrorCampo.Codigo.LONGITUD, "Tiene que tener al menos 3 caracteres")));
                });
        verifyNoInteractions(usuarioRepository);
    }
}
