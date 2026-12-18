# LiDAR Scan (iPhone)

App para capturar nuvens de pontos coloridas com o sensor LiDAR do iPhone (12 Pro ou superior / iPad Pro)
e exportar para LAS, PTS, XYZ e PLY, para uso no Autodesk ReCap → Revit, CloudCompare etc.

## Versão 0.1 – o que já faz
- Captura LiDAR ao vivo com prévia da nuvem sobre a câmera
- Nuvem colorida (cor da câmera), sem pontos duplicados (grade de 1 a 3 cm)
- Ajustes: espaçamento dos pontos, distância máxima, filtro de confiança
- Lista de capturas, visualizador 3D (girar/zoom)
- Exportação **LAS 1.2** (ReCap/Revit), **PTS**, **XYZ**, **PLY**, em metros com eixo Z para cima
- Arquivos acessíveis no app Arquivos: *No meu iPhone › LiDAR Scan*

## Próximas etapas
1. Vista 2D da fachada (projeção ortogonal com escala) com medição e exportação DXF/PDF
2. Planta baixa com RoomPlan (vários cômodos/andares), DXF/PDF com cotas
3. Correção de escala por medida de referência, IFC para o Revit

## Compilação (sem Mac)
O GitHub Actions compila o app num Mac na nuvem a cada envio para a branch `main`
(arquivo `.github/workflows/build.yml`). O resultado é o arquivo **LidarScan.ipa**, sem assinatura.

Para baixar: repositório no GitHub › aba **Actions** › última execução verde › seção **Artifacts** › `LidarScan-ipa` (vem em .zip; extraia o .ipa).

## Instalação no iPhone com Windows (gratuito, Apple ID comum)
1. No PC, instale o **iTunes** e o **iCloud** baixados do site da Apple (não a versão da Microsoft Store).
2. Instale o **Sideloadly** (sideloadly.io).
3. Conecte o iPhone por cabo, desbloqueie e toque em "Confiar neste computador".
4. Abra o Sideloadly, arraste o `LidarScan.ipa`, informe um Apple ID (recomendado: um Apple ID secundário) e clique em **Start**.
5. No iPhone: **Ajustes › Geral › VPN e Gerenciamento de Dispositivo** › confie no seu Apple ID.
6. No iPhone: **Ajustes › Privacidade e Segurança › Modo de Desenvolvedor** › ativar (o iPhone reinicia).
7. Com Apple ID gratuito o app expira em **7 dias**: basta repetir o passo 4 (os dados do app são mantidos).

## Dicas de captura
- Mova o iPhone devagar, a 1–3 m das superfícies; sobreponha as passadas.
- Interiores: percorra as paredes, aponte também para teto e piso, cantos e esquadrias.
- Fachada: caminhe paralelo a 2–3 m; faça passadas extras inclinando para cima (o alcance útil do LiDAR é ~5 m).
- Sol forte direto, vidro, espelho e superfícies muito escuras reduzem a qualidade.
- Confira 2–3 medidas com trena/trena laser. Precisão típica: 1–3 cm em interiores.

## Usar no Revit
1. Exporte em **LAS** e copie para o PC (AirDrop não funciona no Windows: use iCloud Drive, Google Drive, e-mail ou cabo via iTunes › Compartilhamento de Arquivos).
2. Abra no **Autodesk ReCap** › importe o .las › salve o projeto (.rcp).
3. No Revit: **Inserir › Nuvem de pontos** › selecione o .rcp.
