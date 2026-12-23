package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.exception.Messages;
import com.fiap.mekano.supplies.domain.model.ItemRequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.NfEntrada;
import com.fiap.mekano.supplies.domain.model.NfEntradaDetalhe;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.PageResult;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.StatusRequisicao;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.in.CreateNfEntradaCommand;
import com.fiap.mekano.supplies.domain.port.in.EstoqueServicePort;
import com.fiap.mekano.supplies.domain.port.in.MovimentarEstoqueCommand;
import com.fiap.mekano.supplies.domain.port.in.MovimentoEstoqueResult;
import com.fiap.mekano.supplies.domain.port.in.NfEntradaServicePort;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.NfEntradaFiltro;
import com.fiap.mekano.supplies.domain.port.out.NfEntradaRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class NfEntradaService implements NfEntradaServicePort {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final NfEntradaRepositoryPort nfRepository;
    private final RequisicaoCompraRepositoryPort requisicaoRepository;
    private final EstoqueServicePort estoqueService;
    private final MovimentoEstoqueRepositoryPort movimentoRepository;

    public NfEntradaService(NfEntradaRepositoryPort nfRepository,
                            RequisicaoCompraRepositoryPort requisicaoRepository,
                            EstoqueServicePort estoqueService,
                            MovimentoEstoqueRepositoryPort movimentoRepository) {
        this.nfRepository = nfRepository;
        this.requisicaoRepository = requisicaoRepository;
        this.estoqueService = estoqueService;
        this.movimentoRepository = movimentoRepository;
    }

    @Override
    @Transactional
    public NfEntradaDetalhe registrar(CreateNfEntradaCommand command) {
        if (command == null) {
            throw new AppException(400, Messages.get("nf_entrada.dados.required"));
        }

        NfEntrada nf = NfEntrada.criar(command.chaveAcesso(), command.valorTotal(), command.requisicaoUuid(),
                command.fornecedorNome());
        RequisicaoCompra requisicao = buscarRequisicao(nf.getRequisicaoUuid());
        validarRequisicaoParaNota(requisicao);
        validarTotal(nf, requisicao);

        if (nfRepository.findByChaveAcesso(nf.getChaveAcesso()).isPresent()) {
            Log.warnf("Chave de acesso duplicada: chaveAcesso=%s", nf.getChaveAcesso());
            throw new AppException(409, Messages.get("nf_entrada.chave_acesso.duplicada"));
        }

        NfEntrada salva = nfRepository.save(nf);
        for (ItemRequisicaoCompra item : requisicao.getItens()) {
            movimentar(item, nf.getId(), TipoMovimentoEstoque.CREDITO,
                    OrigemMovimentoEstoque.NF_ENTRADA, "CREDITO");
        }
        if (requisicao.getStatus() == StatusRequisicao.COMPRA_APROVADA) {
            requisicaoRepository.save(requisicao.receber());
        }

        Log.infof("NF de entrada registrada: nfUuid=%s, requisicaoUuid=%s, itens=%d",
                salva.getId(), salva.getRequisicaoUuid(), requisicao.getItens().size());
        return detalhar(salva, requisicao);
    }

    @Override
    public PageResult<NfEntrada> listar(NfEntradaFiltro filtro, int page, int size) {
        int paginaNormalizada = Math.max(page, 0);
        int tamanhoNormalizado = normalizarTamanho(size);
        NfEntradaFiltro filtroNormalizado = filtro == null ? NfEntradaFiltro.vazio() : filtro;

        List<NfEntrada> content = nfRepository.findAll(filtroNormalizado, paginaNormalizada, tamanhoNormalizado);
        long total = nfRepository.count(filtroNormalizado);
        return PageResult.of(content, paginaNormalizada, tamanhoNormalizado, total);
    }

    @Override
    public NfEntradaDetalhe buscar(UUID id) {
        NfEntrada nf = buscarNf(id);
        RequisicaoCompra requisicao = buscarRequisicao(nf.getRequisicaoUuid());
        return detalhar(nf, requisicao);
    }

    @Override
    @Transactional
    public NfEntradaDetalhe cancelar(UUID id, String motivo) {
        NfEntrada nf = buscarNf(id);
        RequisicaoCompra requisicao = buscarRequisicao(nf.getRequisicaoUuid());
        NfEntrada cancelada = nf.cancelar(motivo);

        for (ItemRequisicaoCompra item : requisicao.getItens()) {
            MovimentoEstoqueResult resultado = estornar(item, nf.getId());
            long disponivel = resultado.movimento().getSaldoAtualApos()
                    - resultado.movimento().getSaldoReservadoApos();
            if (disponivel < 0) {
                recusarCancelamentoSemSaldo(nf.getId(), item.getPecaUuid());
            }
        }

        estoqueService.reavaliarMinimo(requisicao.getItens().stream().map(ItemRequisicaoCompra::getPecaUuid).toList());

        NfEntrada salva = nfRepository.save(cancelada);
        Log.infof("NF de entrada cancelada com estorno: nfUuid=%s, itens=%d",
                salva.getId(), requisicao.getItens().size());
        return detalhar(salva, requisicao);
    }

    /** RN-042: estorno que faltaria saldo vira 409 ERR-064; a excecao desfaz a transacao inteira. */
    private MovimentoEstoqueResult estornar(ItemRequisicaoCompra item, UUID nfUuid) {
        try {
            return movimentar(item, nfUuid, TipoMovimentoEstoque.DEBITO,
                    OrigemMovimentoEstoque.NF_ENTRADA_CANCELAMENTO, "ESTORNO");
        } catch (AppException ex) {
            if (ex.getStatus() == 409) {
                recusarCancelamentoSemSaldo(nfUuid, item.getPecaUuid());
            }
            throw ex;
        }
    }

    private static void recusarCancelamentoSemSaldo(UUID nfUuid, UUID pecaUuid) {
        Log.warnf("Cancelamento de NF recusado: estoque ficaria negativo: nfUuid=%s, pecaUuid=%s", nfUuid, pecaUuid);
        throw new AppException(409, Messages.get("nf_entrada.cancelamento.saldo_negativo"));
    }

    /**
     * RN-040 e RN-044: a nota so e aceita para requisicao aprovada (leva a recebida) ou ja recebida
     * sem nota ativa (nova nota apos cancelar a anterior); uma nota ativa por requisicao.
     */
    private void validarRequisicaoParaNota(RequisicaoCompra requisicao) {
        if (nfRepository.existeAtivaPorRequisicao(requisicao.getId())) {
            Log.warnf("Requisicao ja tem NF ativa: requisicaoUuid=%s", requisicao.getId());
            throw new AppException(409, Messages.get("nf_entrada.requisicao.ativa"));
        }
        StatusRequisicao status = requisicao.getStatus();
        if (status != StatusRequisicao.COMPRA_APROVADA && status != StatusRequisicao.PRODUTO_RECEBIDO) {
            Log.warnf("Status invalido para NF: requisicaoUuid=%s, status=%s", requisicao.getId(), status);
            throw new AppException(409, Messages.get("requisicao_compra.receber.sem_aprovacao"));
        }
    }

    /** RN-041: valorTotal deve igualar a soma de quantidade x valor unitario dos itens (ERR-011). */
    private static void validarTotal(NfEntrada nf, RequisicaoCompra requisicao) {
        BigDecimal soma = requisicao.getItens().stream()
                .map(item -> item.getValorUnitario().multiply(BigDecimal.valueOf(item.getQuantidade())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        if (soma.compareTo(nf.getValorTotal()) != 0) {
            Log.warnf("Total da NF diverge da soma dos itens: informado=%s, esperado=%s", nf.getValorTotal(), soma);
            throw new AppException(400, Messages.get("nf_entrada.total.divergente"));
        }
    }

    private NfEntrada buscarNf(UUID id) {
        if (id == null) {
            throw new AppException(400, Messages.get("nf_entrada.id.required"));
        }
        return nfRepository.findById(id)
                .orElseThrow(() -> {
                    Log.warnf("NF de entrada nao encontrada: nfUuid=%s", id);
                    return new AppException(404, Messages.get("nf_entrada.not.found", id));
                });
    }

    private RequisicaoCompra buscarRequisicao(UUID id) {
        return requisicaoRepository.findById(id)
                .orElseThrow(() -> {
                    Log.warnf("Requisicao de compra nao encontrada: requisicaoUuid=%s", id);
                    return new AppException(404, Messages.get("requisicao_compra.not.found", id));
                });
    }

    private MovimentoEstoqueResult movimentar(ItemRequisicaoCompra item, UUID nfUuid, TipoMovimentoEstoque tipo,
                                              OrigemMovimentoEstoque origem, String sufixo) {
        String idempotencyKey = "nf:%s:%s:%s".formatted(nfUuid, item.getPecaUuid(), sufixo);
        return estoqueService.aplicarMovimento(new MovimentarEstoqueCommand(
                item.getPecaUuid(),
                tipo,
                item.getQuantidade(),
                origem,
                nfUuid,
                idempotencyKey));
    }

    private NfEntradaDetalhe detalhar(NfEntrada nf, RequisicaoCompra requisicao) {
        return new NfEntradaDetalhe(
                nf,
                requisicao.getItens(),
                movimentoRepository.findByReferenciaUuid(nf.getId()));
    }

    private static int normalizarTamanho(int size) {
        if (size <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }
}
