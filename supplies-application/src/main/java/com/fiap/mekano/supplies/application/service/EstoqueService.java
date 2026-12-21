package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.exception.Messages;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.ItemRequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.PageResult;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.in.EstoqueServicePort;
import com.fiap.mekano.supplies.domain.port.in.MovimentarEstoqueCommand;
import com.fiap.mekano.supplies.domain.port.in.MovimentoEstoqueResult;
import com.fiap.mekano.supplies.domain.port.out.EstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@ApplicationScoped
public class EstoqueService implements EstoqueServicePort {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final EstoqueRepositoryPort estoqueRepository;
    private final MovimentoEstoqueRepositoryPort movimentoRepository;
    private final PecaCatalogoLotes catalogo;
    private final EstoqueMinimoAvaliador minimoAvaliador;
    private final RequisicaoCompraRepositoryPort requisicaoRepository;

    public EstoqueService(EstoqueRepositoryPort estoqueRepository,
                          MovimentoEstoqueRepositoryPort movimentoRepository,
                          PecaCatalogoLotes catalogo,
                          EstoqueMinimoAvaliador minimoAvaliador,
                          RequisicaoCompraRepositoryPort requisicaoRepository) {
        this.estoqueRepository = estoqueRepository;
        this.movimentoRepository = movimentoRepository;
        this.catalogo = catalogo;
        this.minimoAvaliador = minimoAvaliador;
        this.requisicaoRepository = requisicaoRepository;
    }

    @Override
    @Transactional
    public Estoque obterOuCriar(UUID pecaUuid) {
        validarPecaUuid(pecaUuid);
        return estoqueRepository.findOrCreateAndLock(pecaUuid);
    }

    @Override
    @Transactional
    public Estoque buscar(UUID pecaUuid) {
        validarPecaUuid(pecaUuid);
        catalogo.exigirAtiva(pecaUuid);
        return estoqueRepository.findOrCreateAndLock(pecaUuid);
    }

    @Override
    @Transactional
    public Estoque definirMinimo(UUID pecaUuid, Long estoqueMinimo) {
        validarPecaUuid(pecaUuid);
        if (estoqueMinimo == null || estoqueMinimo < 0) {
            throw new AppException(400, Messages.get("estoque.minimo.invalido"));
        }
        catalogo.exigirAtiva(pecaUuid);
        Estoque estoque = estoqueRepository.findOrCreateAndLock(pecaUuid);
        Estoque atualizado = estoqueRepository.save(estoque.definirMinimo(estoqueMinimo));
        Log.infof("Estoque minimo definido: pecaUuid=%s, estoqueMinimo=%d, disponivel=%d",
                pecaUuid, estoqueMinimo, atualizado.disponivel());
        minimoAvaliador.reavaliar(atualizado);
        return atualizado;
    }

    @Override
    @Transactional
    public MovimentoEstoqueResult baixaManual(UUID pecaUuid, Long quantidade, String motivo) {
        validarPecaUuid(pecaUuid);
        if (quantidade == null || quantidade <= 0) {
            throw new AppException(400, Messages.get("estoque.quantidade.invalida"));
        }
        if (motivo == null || motivo.isBlank()) {
            throw new AppException(400, Messages.get("estoque.baixa.motivo.required"));
        }
        catalogo.exigirAtiva(pecaUuid);
        MovimentoEstoqueResult resultado = aplicarMovimento(new MovimentarEstoqueCommand(
                pecaUuid, TipoMovimentoEstoque.DEBITO, quantidade, OrigemMovimentoEstoque.AJUSTE,
                null, "baixa:%s".formatted(UUID.randomUUID())));
        reavaliarMinimo(List.of(pecaUuid));
        // O ledger nao tem coluna de motivo (DATA_MODEL §2.4.2): o motivo fica na trilha de log.
        Log.infof("Baixa manual de estoque: pecaUuid=%s, quantidade=%d, motivo=%s, movimentoUuid=%s",
                pecaUuid, quantidade, motivo.trim(), resultado.movimento().getId());
        return resultado;
    }

    @Override
    public PageResult<Estoque> listarAbaixoMinimo(int page, int size) {
        int pageNormalizada = Math.max(page, 0);
        int sizeNormalizado = normalizarTamanho(size);
        var content = estoqueRepository.findAbaixoMinimo(pageNormalizada, sizeNormalizado);
        long total = estoqueRepository.countAbaixoMinimo();
        return PageResult.of(content, pageNormalizada, sizeNormalizado, total);
    }

    @Override
    @Transactional
    public MovimentoEstoqueResult movimentar(MovimentarEstoqueCommand command) {
        validarCommand(command);
        PecaCatalogItem peca = catalogo.exigirAtiva(command.pecaUuid());

        // RESERVA sem saldo e aceita (RN-011): a parte sem cobertura vira requisicao ORDEM_SERVICO.
        long faltante = 0;
        if (command.tipo() == TipoMovimentoEstoque.RESERVA) {
            faltante = estoqueRepository.findOrCreateAndLock(command.pecaUuid())
                    .faltanteParaReserva(command.quantidade());
            if (faltante > 0 && command.referenciaUuid() == null) {
                throw new AppException(400, Messages.get("estoque.reserva.referencia.required"));
            }
        }

        MovimentoEstoqueResult resultado = aplicarMovimento(command);
        if (resultado.idempotente()) {
            return resultado;
        }
        if (faltante > 0) {
            RequisicaoCompra requisicao = RequisicaoCompra.criarPorOrdemServico(
                    List.of(ItemRequisicaoCompra.criar(peca.uuid(), peca.codigo(), peca.descricao(),
                            faltante, peca.valorUnitario())),
                    command.referenciaUuid(),
                    "Reserva sem saldo da OS " + command.referenciaUuid());
            requisicaoRepository.save(requisicao);
            Log.infof("Reserva pendente: requisicaoUuid=%s, osUuid=%s, pecaUuid=%s, faltante=%d",
                    requisicao.getId(), command.referenciaUuid(), command.pecaUuid(), faltante);
        }
        reavaliarMinimo(List.of(command.pecaUuid()));
        return new MovimentoEstoqueResult(resultado.movimento(), false, faltante > 0, faltante);
    }

    @Override
    @Transactional
    public void reavaliarMinimo(Collection<UUID> pecaUuids) {
        for (UUID pecaUuid : new LinkedHashSet<>(pecaUuids)) {
            minimoAvaliador.reavaliar(estoqueRepository.findOrCreateAndLock(pecaUuid));
        }
    }

    @Override
    @Transactional
    public MovimentoEstoqueResult aplicarMovimento(MovimentarEstoqueCommand command) {
        validarCommand(command);
        String idempotencyKey = command.idempotencyKey().trim();

        var existente = movimentoRepository.findByIdempotencyKey(idempotencyKey);
        if (existente.isPresent()) {
            return duplicata(existente.get(), command);
        }

        Estoque estoque = estoqueRepository.findOrCreateAndLock(command.pecaUuid());

        existente = movimentoRepository.findByIdempotencyKey(idempotencyKey);
        if (existente.isPresent()) {
            return duplicata(existente.get(), command);
        }

        Estoque atualizado = estoque.aplicar(command.tipo(), command.quantidade());
        MovimentoEstoque movimento = MovimentoEstoque.criar(
                command.pecaUuid(),
                command.tipo(),
                command.quantidade(),
                atualizado.getSaldoAtual(),
                atualizado.getSaldoReservado(),
                command.origem(),
                command.referenciaUuid(),
                idempotencyKey);

        estoqueRepository.save(atualizado);
        MovimentoEstoque salvo = movimentoRepository.save(movimento);
        Log.infof("Movimento de estoque registrado: pecaUuid=%s, tipo=%s, quantidade=%s, saldoAtual=%s, saldoReservado=%s",
                salvo.getPecaUuid(), salvo.getTipo(), salvo.getQuantidade(),
                salvo.getSaldoAtualApos(), salvo.getSaldoReservadoApos());
        return new MovimentoEstoqueResult(salvo, false);
    }

    private MovimentoEstoqueResult duplicata(MovimentoEstoque existente, MovimentarEstoqueCommand command) {
        boolean mesmaOperacao = existente.getPecaUuid().equals(command.pecaUuid())
                && existente.getTipo() == command.tipo()
                && existente.getQuantidade() == command.quantidade()
                && existente.getOrigem() == command.origem()
                && Objects.equals(existente.getReferenciaUuid(), command.referenciaUuid());
        if (!mesmaOperacao) {
            Log.warn("Chave de idempotencia reutilizada com dados diferentes");
            throw new AppException(409, Messages.get("estoque.idempotency.conflito"));
        }
        Log.infof("Movimento de estoque repetido: movimentoUuid=%s, pecaUuid=%s",
                existente.getId(), existente.getPecaUuid());
        return new MovimentoEstoqueResult(existente, true);
    }

    private static void validarCommand(MovimentarEstoqueCommand command) {
        if (command == null) {
            throw new AppException(400, Messages.get("estoque.movimento.required"));
        }
        validarPecaUuid(command.pecaUuid());
        if (command.tipo() == null) {
            throw new AppException(400, Messages.get("estoque.tipo.required"));
        }
        if (command.quantidade() == null || command.quantidade() <= 0) {
            throw new AppException(400, Messages.get("estoque.quantidade.invalida"));
        }
        if (command.origem() == null) {
            throw new AppException(400, Messages.get("estoque.origem.required"));
        }
        if (command.idempotencyKey() == null || command.idempotencyKey().isBlank()
                || command.idempotencyKey().length() > 200) {
            throw new AppException(400, Messages.get("estoque.idempotency.required"));
        }
    }

    private static void validarPecaUuid(UUID pecaUuid) {
        if (pecaUuid == null) {
            throw new AppException(400, Messages.get("estoque.peca.required"));
        }
    }

    private static int normalizarTamanho(int size) {
        if (size <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }
}
