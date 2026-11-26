package org.amerp.reportxlsx;

import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.compiere.process.ProcessInfoParameter;
import org.compiere.process.SvrProcess;
import org.compiere.util.DB;
import org.compiere.util.Env;
import org.compiere.util.Msg;

public class AMNPayrollListByConceptXlsx extends SvrProcess {

    private int p_AD_Client_ID = 0;
    private int p_AD_Org_ID = 0;
    private int p_AD_Role_ID = 0;
    private int p_C_Currency_ID = 0;
    private int p_AMN_Process_ID = 0;
    private int p_AMN_Contract_ID = 0;
    private String p_AMN_Concept_Types_ID_List = null;
    private int p_AMN_Period_ID = 0;
    private int p_AMN_Location_ID = 0;
    private String p_ShowLocation = "N";
    private int p_AMN_Employee_ID = 0;
    private String p_IsSummary = "N";

    // Estructura para columnas dinámicas de conceptos
    private static class ConceptCol {
        int conceptTypeId;
        BigDecimal calcOrder;
        String label;

        ConceptCol(int id, BigDecimal order, String label) {
            this.conceptTypeId = id;
            this.calcOrder = order;
            this.label = label;
        }
    }

    // Estructura para cada fila de recibo (AMN_Payroll_ID)
    private static class PayrollRow {
        int payrollId;
        String contractKey;
        String contractLabel;
        String locLabel;
        String empValue;
        String empName;
        Map<Integer, BigDecimal> valuesByConcept = new LinkedHashMap<>();
    }

    @Override
    protected void prepare() {
        p_AD_Client_ID = Env.getAD_Client_ID(getCtx());
        p_AD_Role_ID = Env.getAD_Role_ID(getCtx());

        for (ProcessInfoParameter para : getParameter()) {
            String name = para.getParameterName();
            if (para.getParameter() == null) {
                continue;
            }
            switch (name) {
                case "AD_Client_ID":
                    p_AD_Client_ID = para.getParameterAsInt();
                    break;
                case "AD_Org_ID":
                    p_AD_Org_ID = para.getParameterAsInt();
                    break;
                case "AD_Role_ID":
                    p_AD_Role_ID = para.getParameterAsInt();
                    break;
                case "C_Currency_ID":
                    p_C_Currency_ID = para.getParameterAsInt();
                    break;
                case "AMN_Process_ID":
                    p_AMN_Process_ID = para.getParameterAsInt();
                    break;
                case "AMN_Contract_ID":
                    p_AMN_Contract_ID = para.getParameterAsInt();
                    break;
                case "AMN_Concept_Types_ID_List":
                    p_AMN_Concept_Types_ID_List = para.getParameterAsString();
                    break;
                case "AMN_Period_ID":
                    p_AMN_Period_ID = para.getParameterAsInt();
                    break;
                case "AMN_Location_ID":
                    p_AMN_Location_ID = para.getParameterAsInt();
                    break;
                case "ShowLocation":
                    p_ShowLocation = para.getParameterAsString();
                    break;
                case "AMN_Employee_ID":
                    p_AMN_Employee_ID = para.getParameterAsInt();
                    break;
                case "IsSummary":
                    p_IsSummary = para.getParameterAsString();
                    break;
                default:
                    log.log(Level.WARNING, "Parámetro desconocido: " + name);
                    break;
            }
        }
    }

    @Override
    protected String doIt() throws Exception {
        if (p_AMN_Period_ID <= 0) {
            return "@Error@ AMN_Period_ID es obligatorio.";
        }

        String repName = "";
        String repTaxId = "";
        String periodName = "";

        // Mapas ordenados para pivotar filas y columnas dinámicamente
        Map<Integer, ConceptCol> conceptColumns = new LinkedHashMap<>();
        Map<Integer, PayrollRow> payrollRows = new LinkedHashMap<>();

        String sql = buildQuery();
        try (PreparedStatement pstmt = DB.prepareStatement(sql, get_TrxName())) {
            int idx = 1;
            // 1..7: report_header
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 1
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 2
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 3
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 4
            pstmt.setInt(idx++, p_AD_Client_ID);               // 5
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 6
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 7

            // 8..11: loc_value y localidad en payroll_rows
            pstmt.setInt(idx++, p_AMN_Location_ID);             // 8
            pstmt.setString(idx++, p_ShowLocation);            // 9
            pstmt.setInt(idx++, p_AMN_Location_ID);             // 10
            pstmt.setString(idx++, p_ShowLocation);            // 11

            // 12..13: contract_access (rol)
            pstmt.setInt(idx++, p_AD_Role_ID);                 // 12
            pstmt.setInt(idx++, p_AD_Role_ID);                 // 13

            // 14..15: amn_concept_types_proc (proceso)
            pstmt.setInt(idx++, p_AMN_Process_ID);              // 14
            pstmt.setInt(idx++, p_AMN_Process_ID);              // 15

            // 16..18: amn_concept_types_proc (lista de conceptos: ? IS NULL OR ? = '' OR ... string_to_array(?, ...))
            pstmt.setString(idx++, p_AMN_Concept_Types_ID_List); // 16
            pstmt.setString(idx++, p_AMN_Concept_Types_ID_List); // 17
            pstmt.setString(idx++, p_AMN_Concept_Types_ID_List); // 18

            // 19..28: WHERE de payroll_rows
            pstmt.setInt(idx++, p_AD_Client_ID);               // 19
            pstmt.setInt(idx++, p_AMN_Period_ID);               // 20
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 21
            pstmt.setInt(idx++, p_AD_Org_ID);                  // 22
            pstmt.setInt(idx++, p_AMN_Contract_ID);             // 23
            pstmt.setInt(idx++, p_AMN_Contract_ID);             // 24
            pstmt.setInt(idx++, p_AMN_Location_ID);             // 25
            pstmt.setInt(idx++, p_AMN_Location_ID);             // 26
            pstmt.setInt(idx++, p_AMN_Employee_ID);             // 27
            pstmt.setInt(idx++, p_AMN_Employee_ID);             // 28

            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    if (repName.isEmpty()) {
                        repName = rs.getString("rep_name");
                        repTaxId = rs.getString("rep_taxid");
                        periodName = rs.getString("periodo");
                    }

                    int conceptId = rs.getInt("amn_concept_types_id");
                    if (!rs.wasNull() && conceptId > 0) {
                        conceptColumns.computeIfAbsent(conceptId, id -> {
                            try {
                                return new ConceptCol(
                                    id,
                                    rs.getBigDecimal("calcorder"),
                                    rs.getString("concepto_columna")
                                );
                            } catch (Exception e) {
                                return new ConceptCol(id, BigDecimal.ZERO, "");
                            }
                        });
                    }

                    int payrollId = rs.getInt("amn_payroll_id");
                    PayrollRow row = payrollRows.computeIfAbsent(payrollId, id -> {
                        PayrollRow r = new PayrollRow();
                        try {
                            r.payrollId = id;
                            String cVal = rs.getString("c_value");
                            String cTipo = rs.getString("c_tipo");
                            r.contractKey = cVal;
                            r.contractLabel = cVal + " - " + cTipo;
                            String locVal = rs.getString("loc_value");
                            String locName = rs.getString("localidad");
                            r.locLabel = "XX".equals(locVal) ? locName : (locVal + " - " + locName);
                            r.empValue = rs.getString("value_emp");
                            r.empName = rs.getString("empleado");
                        } catch (Exception e) {
                            log.log(Level.SEVERE, e.getMessage(), e);
                        }
                        return r;
                    });

                    if (conceptId > 0) {
                        BigDecimal qty = rs.getBigDecimal("cantidad");
                        if (qty != null) {
                            row.valuesByConcept.merge(conceptId, qty, BigDecimal::add);
                        }
                    }
                }
            }
        }

        // Ordenar las columnas dinámicas por calcorder y luego por etiqueta
        List<ConceptCol> sortedConcepts = new ArrayList<>(conceptColumns.values());
        sortedConcepts.sort((a, b) -> {
            BigDecimal o1 = a.calcOrder != null ? a.calcOrder : BigDecimal.valueOf(999999);
            BigDecimal o2 = b.calcOrder != null ? b.calcOrder : BigDecimal.valueOf(999999);
            int cmp = o1.compareTo(o2);
            return cmp != 0 ? cmp : a.label.compareToIgnoreCase(b.label);
        });

        File excelFile = generateExcel(repName, repTaxId, periodName, sortedConcepts, new ArrayList<>(payrollRows.values()));

        // Descargar automáticamente en el navegador de iDempiere (ZK WebUI)
        if (processUI != null) {
            processUI.download(excelFile);
        }

        return "@OK@ - Archivo generado: " + excelFile.getName();
    }

    private File generateExcel(String repName, String repTaxId, String periodName,
                               List<ConceptCol> concepts, List<PayrollRow> rows) throws Exception {

        XSSFWorkbook wb = new XSSFWorkbook();
        Sheet sheet = wb.createSheet("Nomina_Conceptos");

        // Fuentes
        Font titleFont = wb.createFont();
        titleFont.setFontName("Arial");
        titleFont.setFontHeightInPoints((short) 13);
        titleFont.setBold(true);

        Font subTitleFont = wb.createFont();
        subTitleFont.setFontName("Arial");
        subTitleFont.setFontHeightInPoints((short) 10);
        subTitleFont.setBold(true);

        Font headerFont = wb.createFont();
        headerFont.setFontName("Arial");
        headerFont.setFontHeightInPoints((short) 9);
        headerFont.setBold(true);
        headerFont.setColor(IndexedColors.WHITE.getIndex());

        Font dataFont = wb.createFont();
        dataFont.setFontName("Arial");
        dataFont.setFontHeightInPoints((short) 9);

        Font totalFont = wb.createFont();
        totalFont.setFontName("Arial");
        totalFont.setFontHeightInPoints((short) 9);
        totalFont.setBold(true);

        // Formatos
        DataFormat df = wb.createDataFormat();
        short numFormat = df.getFormat("#,##0.00");

        // Estilos
        CellStyle titleStyle = wb.createCellStyle();
        titleStyle.setFont(titleFont);
        titleStyle.setAlignment(HorizontalAlignment.CENTER);

        CellStyle subTitleStyle = wb.createCellStyle();
        subTitleStyle.setFont(subTitleFont);

        CellStyle headerStyle = wb.createCellStyle();
        headerStyle.setFont(headerFont);
        headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        headerStyle.setAlignment(HorizontalAlignment.CENTER);
        headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        headerStyle.setWrapText(true);
        setBorders(headerStyle, BorderStyle.THIN);

        CellStyle textCellStyle = wb.createCellStyle();
        textCellStyle.setFont(dataFont);
        textCellStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        setBorders(textCellStyle, BorderStyle.THIN);

        CellStyle centerCellStyle = wb.createCellStyle();
        centerCellStyle.setFont(dataFont);
        centerCellStyle.setAlignment(HorizontalAlignment.CENTER);
        centerCellStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        setBorders(centerCellStyle, BorderStyle.THIN);

        CellStyle numCellStyle = wb.createCellStyle();
        numCellStyle.setFont(dataFont);
        numCellStyle.setDataFormat(numFormat);
        numCellStyle.setAlignment(HorizontalAlignment.RIGHT);
        numCellStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        setBorders(numCellStyle, BorderStyle.THIN);

        CellStyle subTotalTextStyle = wb.createCellStyle();
        subTotalTextStyle.setFont(totalFont);
        subTotalTextStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        subTotalTextStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        subTotalTextStyle.setAlignment(HorizontalAlignment.RIGHT);
        setBorders(subTotalTextStyle, BorderStyle.THIN);

        CellStyle subTotalNumStyle = wb.createCellStyle();
        subTotalNumStyle.setFont(totalFont);
        subTotalNumStyle.setDataFormat(numFormat);
        subTotalNumStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        subTotalNumStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        subTotalNumStyle.setAlignment(HorizontalAlignment.RIGHT);
        setBorders(subTotalNumStyle, BorderStyle.THIN);

        CellStyle grandTotalTextStyle = wb.createCellStyle();
        grandTotalTextStyle.setFont(totalFont);
        grandTotalTextStyle.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
        grandTotalTextStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        grandTotalTextStyle.setAlignment(HorizontalAlignment.RIGHT);
        setBorders(grandTotalTextStyle, BorderStyle.MEDIUM);

        CellStyle grandTotalNumStyle = wb.createCellStyle();
        grandTotalNumStyle.setFont(totalFont);
        grandTotalNumStyle.setDataFormat(numFormat);
        grandTotalNumStyle.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
        grandTotalNumStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        grandTotalNumStyle.setAlignment(HorizontalAlignment.RIGHT);
        setBorders(grandTotalNumStyle, BorderStyle.MEDIUM);

        // Columnas fijas: 0=Contrato, 1=Localidad, 2=Código, 3=Trabajador, 4=Recibo
        int fixedCols = 5;
        int totalColIndex = fixedCols + concepts.size();

        // --- CABECERA DEL REPORTE ---
        Row r0 = sheet.createRow(0);
        r0.createCell(0).setCellValue(repName);
        r0.getCell(0).setCellStyle(subTitleStyle);

        Cell cTitle = r0.createCell(2);
        cTitle.setCellValue(Msg.translate(getCtx(), "PayrollListByConcept")+ " - Xlsx");
        cTitle.setCellStyle(titleStyle);
        if (totalColIndex > 2) {
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 2, totalColIndex));
        }

        Row r1 = sheet.createRow(1);
        r1.createCell(0).setCellValue(repTaxId);
        r1.getCell(0).setCellStyle(subTitleStyle);

        Cell cPeriod = r1.createCell(2);
        cPeriod.setCellValue("Período: " + (periodName != null ? periodName : ""));
        cPeriod.setCellStyle(subTitleStyle);

        Row r2 = sheet.createRow(2);
        r2.createCell(0).setCellValue("Fecha: " + new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Timestamp(System.currentTimeMillis())));

        // --- ENCABEZADO DE TABLA (Fila 4) ---
        int headerRowIdx = 4;
        Row headerRow = sheet.createRow(headerRowIdx);
        headerRow.setHeightInPoints(28);

        String[] fixedHeaders = {"Contrato", "Localidad", "Código", "Trabajador", "Recibo"};
        for (int i = 0; i < fixedHeaders.length; i++) {
            Cell cell = headerRow.createCell(i);
            cell.setCellValue(fixedHeaders[i]);
            cell.setCellStyle(headerStyle);
        }

        for (int i = 0; i < concepts.size(); i++) {
            Cell cell = headerRow.createCell(fixedCols + i);
            cell.setCellValue(concepts.get(i).label);
            cell.setCellStyle(headerStyle);
        }

        Cell totalHeader = headerRow.createCell(totalColIndex);
        totalHeader.setCellValue("Total Fila");
        totalHeader.setCellStyle(headerStyle);

        // Congelar encabezados y columnas de identificación
        sheet.createFreezePane(fixedCols, headerRowIdx + 1);

        // --- FILAS DE DATOS Y SUBTOTALES POR CONTRATO ---
        int currentRowIdx = headerRowIdx + 1;
        String currentContract = null;
        int contractStartRow = currentRowIdx;
        List<Integer> contractSubtotalRows = new ArrayList<>();

        for (int i = 0; i < rows.size(); i++) {
            PayrollRow pr = rows.get(i);

            if (currentContract != null && !currentContract.equals(pr.contractKey)) {
                writeContractSubtotal(sheet, currentRowIdx, contractStartRow, currentRowIdx - 1,
                        fixedCols, totalColIndex, currentContract, subTotalTextStyle, subTotalNumStyle);
                contractSubtotalRows.add(currentRowIdx);
                currentRowIdx++;
                contractStartRow = currentRowIdx;
            }
            currentContract = pr.contractKey;

            Row row = sheet.createRow(currentRowIdx);
            createTextCell(row, 0, pr.contractLabel, textCellStyle);
            createTextCell(row, 1, pr.locLabel, textCellStyle);
            createTextCell(row, 2, pr.empValue, centerCellStyle);
            createTextCell(row, 3, pr.empName, textCellStyle);

            Cell cRecibo = row.createCell(4);
            cRecibo.setCellValue(pr.payrollId);
            cRecibo.setCellStyle(centerCellStyle);

            for (int c = 0; c < concepts.size(); c++) {
                int colIdx = fixedCols + c;
                BigDecimal val = pr.valuesByConcept.get(concepts.get(c).conceptTypeId);
                Cell cell = row.createCell(colIdx);
                cell.setCellStyle(numCellStyle);
                if (val != null && val.compareTo(BigDecimal.ZERO) != 0) {
                    cell.setCellValue(val.doubleValue());
                }
            }

            // Fórmula Total Fila
            Cell rowTotalCell = row.createCell(totalColIndex);
            rowTotalCell.setCellStyle(subTotalNumStyle);
            if (!concepts.isEmpty()) {
                String startCol = CellReference.convertNumToColString(fixedCols);
                String endCol = CellReference.convertNumToColString(totalColIndex - 1);
                int excelRowNum = currentRowIdx + 1;
                rowTotalCell.setCellFormula("SUM(" + startCol + excelRowNum + ":" + endCol + excelRowNum + ")");
            } else {
                rowTotalCell.setCellValue(0);
            }

            currentRowIdx++;
        }

        // Último subtotal de contrato
        if (currentContract != null) {
            writeContractSubtotal(sheet, currentRowIdx, contractStartRow, currentRowIdx - 1,
                    fixedCols, totalColIndex, currentContract, subTotalTextStyle, subTotalNumStyle);
            contractSubtotalRows.add(currentRowIdx);
            currentRowIdx++;
        }

        // --- TOTAL GENERAL (Sumando las filas de subtotal de cada contrato) ---
        if (!contractSubtotalRows.isEmpty()) {
            Row grandRow = sheet.createRow(currentRowIdx);
            for (int c = 0; c < fixedCols; c++) {
                Cell cell = grandRow.createCell(c);
                cell.setCellStyle(grandTotalTextStyle);
            }
            grandRow.getCell(fixedCols - 1).setCellValue("TOTAL GENERAL");
            sheet.addMergedRegion(new CellRangeAddress(currentRowIdx, currentRowIdx, 0, fixedCols - 1));

            for (int c = fixedCols; c <= totalColIndex; c++) {
                Cell cell = grandRow.createCell(c);
                cell.setCellStyle(grandTotalNumStyle);
                String colLetter = CellReference.convertNumToColString(c);
                StringBuilder formula = new StringBuilder();
                for (int sRow : contractSubtotalRows) {
                    if (formula.length() > 0) {
                        formula.append("+");
                    }
                    formula.append(colLetter).append(sRow + 1);
                }
                cell.setCellFormula(formula.toString());
            }
        }

        // Ajuste automático de ancho de columnas
        for (int c = 0; c <= totalColIndex; c++) {
            sheet.autoSizeColumn(c);
            int width = sheet.getColumnWidth(c);
            sheet.setColumnWidth(c, Math.min(width + 600, 12000));
        }

        File outFile = File.createTempFile("PayrollListByConcept_", ".xlsx");
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            wb.write(fos);
        }
        wb.close();
        return outFile;
    }

    private void writeContractSubtotal(Sheet sheet, int rowIdx, int startRow, int endRow,
                                       int fixedCols, int totalColIndex, String contractCode,
                                       CellStyle textStyle, CellStyle numStyle) {
        Row subRow = sheet.createRow(rowIdx);
        for (int c = 0; c < fixedCols; c++) {
            Cell cell = subRow.createCell(c);
            cell.setCellStyle(textStyle);
        }
        subRow.getCell(fixedCols - 1).setCellValue("Total Contrato " + contractCode);
        sheet.addMergedRegion(new CellRangeAddress(rowIdx, rowIdx, 0, fixedCols - 1));

        for (int c = fixedCols; c <= totalColIndex; c++) {
            Cell cell = subRow.createCell(c);
            cell.setCellStyle(numStyle);
            String colLetter = CellReference.convertNumToColString(c);
            cell.setCellFormula("SUM(" + colLetter + (startRow + 1) + ":" + colLetter + (endRow + 1) + ")");
        }
    }

    private void createTextCell(Row row, int col, String value, CellStyle style) {
        Cell cell = row.createCell(col);
        cell.setCellValue(value != null ? value : "");
        cell.setCellStyle(style);
    }

    private void setBorders(CellStyle style, BorderStyle border) {
        style.setBorderTop(border);
        style.setBorderBottom(border);
        style.setBorderLeft(border);
        style.setBorderRight(border);
    }

    private String buildQuery() {
        return "WITH report_header AS ("
            + " SELECT DISTINCT ON (cli.ad_client_id)"
            + " cli.ad_client_id AS rep_client_id,"
            + " CASE WHEN (? <= 0) THEN 0 ELSE ? END AS rep_org_id,"
            + " CASE WHEN (? <= 0) THEN concat(COALESCE(cli.name, cli.value), ' - Consolidado') ELSE COALESCE(org.name, org.value, '') END AS rep_name,"
            + " CASE WHEN (? <= 0) THEN '' ELSE COALESCE(orginfo.taxid, '') END AS rep_taxid"
            + " FROM adempiere.ad_client cli"
            + " JOIN adempiere.ad_org org ON org.ad_client_id = cli.ad_client_id"
            + " JOIN adempiere.ad_orginfo orginfo ON orginfo.ad_org_id = org.ad_org_id"
            + " WHERE cli.ad_client_id = ? AND (? <= 0 OR org.ad_org_id = ?)"
            + " ORDER BY cli.ad_client_id, org.ad_org_id"
            + "), payroll_rows AS ("
            + " SELECT pyr.amn_payroll_id, prd.name AS periodo,"
            + " CASE WHEN (? <= 0 AND ? = 'N') THEN 'XX' ELSE COALESCE(lct.value, 'XX') END AS loc_value,"
            + " CASE WHEN (? <= 0 AND ? = 'N') THEN '** Todas las Localidades **' ELSE COALESCE(lct.name, lct.description, '') END AS localidad,"
            + " emp.value AS value_emp, emp.name AS empleado,"
            + " amc.value AS c_value, COALESCE(amc.name, amc.description, '') AS c_tipo,"
            + " cty.amn_concept_types_id, cty.calcorder, cty.value AS cty_value,"
            + " COALESCE(cty.name, cty.description, '') AS concept_type,"
            + " COALESCE(pyr_d.qtyvalue, 0) AS cantidad"
            + " FROM adempiere.amn_payroll pyr"
            + " JOIN adempiere.amn_employee emp ON emp.amn_employee_id = pyr.amn_employee_id"
            + " JOIN adempiere.amn_contract amc ON amc.amn_contract_id = pyr.amn_contract_id"
            + " LEFT JOIN adempiere.amn_period prd ON prd.amn_period_id = pyr.amn_period_id"
            + " LEFT JOIN adempiere.amn_location lct ON lct.amn_location_id = pyr.amn_location_id"
            + " JOIN ("
            + "   SELECT DISTINCT con.amn_contract_id FROM adempiere.amn_contract con"
            + "   JOIN adempiere.amn_role_access rol ON rol.amn_contract_id = con.amn_contract_id"
            + "   JOIN adempiere.amn_process nn ON nn.amn_process_id = rol.amn_process_id AND nn.amn_process_value = 'NN'"
            + "   WHERE (? <= 0 OR rol.ad_role_id = ?)"
            + " ) contract_access ON contract_access.amn_contract_id = emp.amn_contract_id"
            + " LEFT JOIN adempiere.amn_payroll_detail pyr_d ON pyr_d.amn_payroll_id = pyr.amn_payroll_id"
            + " LEFT JOIN adempiere.amn_concept_types_proc ctp ON ctp.amn_concept_types_proc_id = pyr_d.amn_concept_types_proc_id"
            + "   AND (? <= 0 OR ctp.amn_process_id = ?)"
            + "   AND (? IS NULL OR ? = '' OR ctp.amn_concept_types_id = ANY(string_to_array(?, ',')::int[]))"
            + " LEFT JOIN adempiere.amn_concept_types cty ON cty.amn_concept_types_id = ctp.amn_concept_types_id"
            + " LEFT JOIN adempiere.amn_process prc ON prc.amn_process_id = ctp.amn_process_id"
            + " WHERE pyr.ad_client_id = ? AND pyr.amn_period_id = ?"
            + "   AND (? <= 0 OR pyr.ad_org_id = ?)"
            + "   AND (? <= 0 OR pyr.amn_contract_id = ?)"
            + "   AND (? <= 0 OR pyr.amn_location_id = ?)"
            + "   AND (? <= 0 OR pyr.amn_employee_id = ?)"
            + ") "
            + "SELECT h.rep_name, h.rep_taxid, p.*,"
            + " CASE WHEN p.amn_concept_types_id IS NULL THEN '' ELSE COALESCE(p.cty_value, '') || ' - ' || p.concept_type END AS concepto_columna"
            + " FROM payroll_rows p CROSS JOIN report_header h"
            + " ORDER BY p.c_value, p.loc_value, p.value_emp, p.amn_payroll_id, p.calcorder NULLS LAST, p.concept_type";
    }
}