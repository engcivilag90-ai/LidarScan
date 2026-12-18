# Medidor AR (Android)

Mede cômodos com a câmera do celular usando o ARCore (Google), sem precisar de LiDAR.
Testado para o Motorola moto g53 5G (compatível com ARCore e Depth API).

## O que faz (v0.1)
- Detecta o piso e as paredes pela câmera; a mira no centro fica **verde** quando há superfície.
- **Cantos:** marque os cantos do cômodo em sequência; a medida de cada parede aparece ao vivo. "Fechar" liga o último canto ao primeiro e calcula a área.
- **Porta/Janela:** marque dois cantos opostos da abertura (ex.: inferior esquerdo e superior direito). O app calcula largura, altura, peitoril e a posição na parede.
- **Pé-direito:** marque um ponto no teto.
- Salva vários cômodos; exporta **DXF** (metros, camadas PAREDES / COTAS / ABERTURAS / TEXTO) e **CSV** (Excel).

## Nuvem de pontos (v0.2)
- Modo **Nuvem**: toque em **● GRAVAR** e ande devagar varrendo paredes, piso e teto a 1–2 m. Os pontos aparecem em verde na tela; **■ PAUSAR** para parar.
- Usa a profundidade do ARCore (Depth API), estimada pela câmera em movimento — não é LiDAR: erro típico de 2 a 5 cm, buracos em paredes lisas.
- **Ajustes:** Detalhado (1 cm, até 2 m) · Normal (2 cm, até 3 m) · Ambiente grande (3 cm, até 4 m). **Apagar** descarta a nuvem.
- A nuvem é salva junto com o cômodo (pode salvar só a nuvem, sem cantos). Na tela do cômodo, a planta mostra a nuvem vista de cima.
- Exporta **LAS 1.2** (ReCap → .rcp → Revit), **PLY** (CloudCompare/Blender) e **XYZ** (texto). Metros, Z para cima, Z = 0 no piso; X/Y coincidem com o DXF do mesmo cômodo exportado sozinho.

## Precisão
Entre ±1 e 5 cm, melhor a curta distância. Confira 2–3 medidas com trena.

## Instalar no celular
1. No celular, abra: https://github.com/engcivilag90-ai/LidarScan/releases/download/android-latest/MedidorAR.apk
2. Toque no arquivo baixado e permita "instalar apps desta fonte" quando o Android pedir.
3. Se pedir, instale/atualize o **Google Play Services para RA** pela Play Store.

Atualizações: baixe o mesmo link de novo e instale por cima (as medidas salvas são mantidas).

## Dicas de medição
- Boa iluminação; aponte para o piso e mova o celular devagar até o piso ser detectado ("Piso: OK").
- Para os cantos, mire na aresta vertical do canto (qualquer altura serve: a medida é feita em planta).
- Paredes lisas e brancas são difíceis: se a mira não ficar verde, mire no rodapé ou no encontro com o piso.
