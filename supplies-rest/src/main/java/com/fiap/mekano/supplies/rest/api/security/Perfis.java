package com.fiap.mekano.supplies.rest.api.security;

/**
 * Perfis do token JWT (claim {@code groups}, SECURITY.md §1.1, §2.1). O administrador herda o perfil de
 * almoxarife, EXCETO na baixa manual (RN-037) e na aprovacao de compra, que sao exclusivas (RN-060).
 */
public final class Perfis {

    public static final String ALMOXARIFE = "almoxarife";
    public static final String ADMINISTRADOR = "administrador";

    public static final String SERVICE_OS = "service:os";
    public static final String SERVICE_EXECUTION = "service:execution";
    public static final String SERVICE_BILLING = "service:billing";
    public static final String SERVICE_REGISTRY = "service:registry";
    public static final String SERVICE_SUPPLIES = "service:supplies-purchase";
    public static final String SERVICE_ESTOQUE = "service:estoque";

    private Perfis() {
    }
}
