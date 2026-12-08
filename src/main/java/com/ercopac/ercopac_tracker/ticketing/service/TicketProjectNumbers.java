package com.ercopac.ercopac_tracker.ticketing.service;

import com.ercopac.ercopac_tracker.ticketing.domain.Ticket;
import com.ercopac.ercopac_tracker.ticketing.domain.TicketCustomerEquipment;

/**
 * N° Commessa (project / order number) of a ticket, resolved in one place for the list and the detail responses.
 * Order of the sources:
 * 1. the number saved on the ticket: typed by hand, or copied from the Projectum project when it was linked;
 * 2. the code of the linked Projectum project (tickets saved before the number was copied), or the number of the linked
 *    project of the customer's Projects tab (added by hand; the number may have been filled in after the link);
 * 3. only when the ticket has no project at all: the project of its equipment, i.e. the Projectum code or the
 *    number of a project added by hand in the customer's Projects tab.
 * Blank values count as missing. Null only when no source has a value.
 */
public final class TicketProjectNumbers {
 private TicketProjectNumbers(){}

 /** Number saved on the ticket, else the code of its linked Projectum project (TicketSummary.projectNumber). */
 public static String savedOrLinked(Ticket t){
  String saved=blankToNull(t.getProjectNumber());
  if(saved!=null)return saved;
  if(t.getProject()!=null)return blankToNull(t.getProject().getCode());
  return t.getCustomerProject()==null?null:blankToNull(t.getCustomerProject().getProjectNumber());
 }

 /** N° Commessa shown in the ticket list and details (TicketSummary.resolvedProjectNumber). */
 public static String resolve(Ticket t){
  String number=savedOrLinked(t);
  if(number!=null)return number;
  // A project chosen on the ticket (linked or manual) wins even without a number: never mix in the equipment's one
  if(t.getProject()!=null||t.getCustomerProject()!=null||blankToNull(t.getProjectName())!=null)return null;
  TicketCustomerEquipment e=t.getEquipment();
  if(e==null)return null;
  if(e.getProject()!=null)return blankToNull(e.getProject().getCode());
  return e.getCustomerProject()==null?null:blankToNull(e.getCustomerProject().getProjectNumber());
 }

 private static String blankToNull(String v){return v==null||v.trim().isEmpty()?null:v.trim();}
}
