SET @cc_dispatch_menu=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID='964005');
SET @cc_dispatch_valid=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID='964005'
  AND PARENT_ID='9640' AND COALESCE(URL,'')='' AND PERMS='mall:care:ship' AND TYPE=2);
SET @cc_compatible=@cc_dispatch_menu=@cc_dispatch_valid;
SET @cc_complete=@cc_compatible AND @cc_dispatch_valid=1;
