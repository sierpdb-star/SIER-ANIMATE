# SIER ANIMATE

Sistema Inteligente de Edição de Retrato.

Aplicativo Android com identidade visual preta e amarelo neon da SIER CORP.

## Pipeline de animação

A primeira versão do motor segue uma abordagem de transferência de movimento, sem depender de uma API de geração de vídeo de terceiros:

1. **Análise do vídeo:** amostrar quadros e detectar pontos corporais (pose/landmarks).
2. **Preparação da foto:** segmentar a pessoa e criar uma malha 2D articulada.
3. **Transferência:** adaptar o esqueleto de referência à proporção da pessoa fotografada e deformar a malha.
4. **Renderização:** compor os quadros e exportar um MP4.

### Estado atual

- O Android já possui a seleção sequencial de foto e vídeo.
- `ReferenceMotionAnalyzer` implementa a primeira etapa: extrai amostras do vídeo e registra landmarks corporais normalizados.
- A análise roda localmente com ML Kit Pose Detection; não envia o vídeo a uma API de geração.
- Segmentação da pessoa, deformação da malha e exportação do vídeo serão implementadas nas próximas etapas. A análise de movimento não deve ser apresentada como vídeo finalizado.

## Desenvolvimento

Abra o projeto no Android Studio e execute `assembleDebug`.
